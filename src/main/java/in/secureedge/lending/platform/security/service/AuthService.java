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
    private final AuditApi audit;

    public record LoginResult(TokenPair tokens, AuthenticatedUser user) {
    }

    public LoginResult login(String username, String password) {
        AuthenticationResult result = users.authenticate(username, password);
        switch (result.status()) {
            case SUCCESS -> {
                audit.recordLogin(result.userId(), username, LoginEvent.LOGIN, null);
                return new LoginResult(tokens.issue(result.user()), result.user());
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

    public LoginResult refresh(String refreshToken) {
        Long userId = tokens.consumeRefreshToken(refreshToken);
        AuthenticatedUser user = users.findActiveById(userId)
                .orElseThrow(TokenService.SecurityErrors::invalidRefresh);
        audit.recordLogin(userId, user.username(), LoginEvent.TOKEN_REFRESH, null);
        return new LoginResult(tokens.rotate(user), user);
    }

    public void logout(Long userId, String username) {
        tokens.revokeAll(userId);
        audit.recordLogin(userId, username, LoginEvent.LOGOUT, null);
    }

    public LoginResult changePassword(Long userId, String current, String next) {
        users.changePassword(userId, current, next);
        tokens.revokeAll(userId);
        AuthenticatedUser user = users.findActiveById(userId).orElseThrow(TokenService.SecurityErrors::invalidRefresh);
        audit.recordLogin(userId, user.username(), LoginEvent.PASSWORD_CHANGED, null);
        return new LoginResult(tokens.issue(user), user);
    }
}
