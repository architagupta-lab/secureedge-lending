package in.secureedge.lending.platform.security.service;

import in.secureedge.lending.platform.audit.api.AuditApi;
import in.secureedge.lending.platform.audit.api.AuditApi.LoginEvent;
import in.secureedge.lending.platform.common.exception.BusinessException;
import in.secureedge.lending.platform.security.service.TokenService.TokenPair;
import in.secureedge.lending.platform.user.api.AuthenticatedUser;
import in.secureedge.lending.platform.user.api.AuthenticationResult;
import in.secureedge.lending.platform.user.api.UserApi;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/** Login / refresh / logout / change-password orchestration, with login audit. */
@Service
@RequiredArgsConstructor
public class AuthService {

    private final UserApi users;
    private final TokenService tokens;
    private final SessionService sessions;
    private final TwoFactorService twoFactor;
    private final AuditApi audit;

    /** Either a session ({@code tokens}, {@code user}) or, when 2FA applies, the OTP step to show ({@code challenge}). */
    public record LoginResult(TokenPair tokens, AuthenticatedUser user, TwoFactorService.Started challenge) {
        LoginResult(TokenPair tokens, AuthenticatedUser user) {
            this(tokens, user, null);
        }
    }

    public LoginResult login(String username, String password) {
        AuthenticationResult result = users.authenticate(username, password);
        switch (result.status()) {
            case SUCCESS -> {
                if (twoFactor.required(result.user())) {
                    // the password was right: no session yet, an OTP goes to the registered mobile (task 42)
                    return new LoginResult(null, null, twoFactor.start(result.user()));
                }
                Long sessionId = sessions.open(result.userId(), username);
                audit.recordLogin(result.userId(), username, LoginEvent.LOGIN, null);
                return new LoginResult(tokens.issue(result.user(), sessionId), result.user());
            }
            case LOCKED -> {
                audit.recordLogin(result.userId(), username, LoginEvent.LOCKED, null);
                throw new BusinessException("SEC-103",
                        "Account locked after repeated failed attempts. Try later or contact admin.",
                        HttpStatus.UNAUTHORIZED);
            }
            default -> {
                audit.recordLogin(result.userId(), username, LoginEvent.FAILED, result.status().name());
                // Same message for unknown user, wrong password and inactive user: no account enumeration.
                throw new BusinessException("SEC-101", "Invalid username or password", HttpStatus.UNAUTHORIZED);
            }
        }
    }

    /** Second step of login: the OTP from the SMS. On success the session starts as for a login without 2FA. */
    public LoginResult verifyTwoFactor(String challengeToken, String otp) {
        Long userId = twoFactor.verify(challengeToken, otp);
        AuthenticatedUser user = users.findActiveById(userId).orElseThrow(TokenService.SecurityErrors::invalidRefresh);
        Long sessionId = sessions.open(userId, user.username());
        audit.recordLogin(userId, user.username(), LoginEvent.LOGIN, "2FA");
        return new LoginResult(tokens.issue(user, sessionId), user);
    }

    public TwoFactorService.Started resendTwoFactor(String challengeToken) {
        return twoFactor.resend(challengeToken);
    }

    public LoginResult refresh(String refreshToken) {
        TokenService.Consumed token = tokens.consumeRefreshToken(refreshToken);
        Long userId = token.userId();
        AuthenticatedUser user = users.findActiveById(userId)
                .orElseThrow(TokenService.SecurityErrors::invalidRefresh);
        // a refresh needs a live session: not ended, not idle for longer than the timeout (task 42)
        if (token.sessionId() == null || !sessions.validateAndTouch(token.sessionId(), userId, user.username())) {
            throw TokenService.SecurityErrors.invalidRefresh();
        }
        audit.recordLogin(userId, user.username(), LoginEvent.TOKEN_REFRESH, null);
        return new LoginResult(tokens.rotate(user, token.sessionId()), user);
    }

    /** Ends the session of the token used; a token without a session ends all of the user's sessions. */
    public void logout(Long userId, String username, Long sessionId) {
        if (sessionId != null) {
            sessions.revoke(sessionId, userId, "LOGOUT");
        } else {
            sessions.revokeAllForUser(userId, "LOGOUT");
        }
        audit.recordLogin(userId, username, LoginEvent.LOGOUT, null);
    }

    public LoginResult changePassword(Long userId, String current, String next) {
        users.changePassword(userId, current, next);
        sessions.revokeAllForUser(userId, "PASSWORD");
        AuthenticatedUser user = users.findActiveById(userId).orElseThrow(TokenService.SecurityErrors::invalidRefresh);
        audit.recordLogin(userId, user.username(), LoginEvent.PASSWORD_CHANGED, null);
        return new LoginResult(tokens.issue(user, sessions.open(userId, user.username())), user);
    }
}
