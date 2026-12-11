package in.secureedge.lending.platform.security.service;

import in.secureedge.lending.platform.audit.api.AuditApi;
import in.secureedge.lending.platform.audit.api.AuditApi.LoginEvent;
import in.secureedge.lending.platform.common.exception.BusinessException;
import in.secureedge.lending.platform.common.security.CurrentUser;
import in.secureedge.lending.platform.common.util.Masking;
import in.secureedge.lending.platform.integration.api.SmsPort;
import in.secureedge.lending.platform.security.config.TwoFactorProperties;
import in.secureedge.lending.platform.security.model.LoginChallenge;
import in.secureedge.lending.platform.security.repository.LoginChallengeRepository;
import in.secureedge.lending.platform.user.api.AuthenticatedUser;
import in.secureedge.lending.platform.user.api.UserApi;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * SMS OTP as the second step of staff login (task 42). {@link #start} runs after the password was right and sends the OTP,
 * {@link #verify} checks it. The OTP and the challenge token are stored as hashes only, the OTP is never logged. This is the
 * app's own second factor; if the bank moves to an IdP (Keycloak / bank IdP) that does 2FA, only the login entry point changes.
 */
@Service
@RequiredArgsConstructor
@EnableConfigurationProperties(TwoFactorProperties.class)
public class TwoFactorService {

    static final String INVALID = "SEC-105";
    static final String NO_MOBILE = "SEC-106";
    static final String WRONG_OTP = "SEC-107";
    static final String LOCKED = "SEC-108";
    static final String RESEND_LIMIT = "SEC-109";

    private final LoginChallengeRepository challenges;
    private final UserApi users;
    private final SmsPort sms;
    private final AuditApi audit;
    private final TwoFactorProperties props;
    private final SecureRandom random = new SecureRandom();

    /** What the client needs to show the OTP screen. */
    public record Started(String challengeToken, String maskedMobile, long otpExpiresInSeconds) {
        @Override
        public String toString() {
            return "Started[redacted]";
        }
    }

    /** Whether this user has to pass the second factor. */
    public boolean required(AuthenticatedUser user) {
        return props.enabled() && (props.roles().isEmpty() || user.roles().stream().anyMatch(props.roles()::contains));
    }

    /** Sends the first OTP. A user without a registered mobile cannot log in while 2FA applies to them. */
    @Transactional
    public Started start(AuthenticatedUser user) {
        String mobile = mobileOf(user.id());
        String token = newToken();
        String tokenHash = sha256(token);
        String otp = newOtp();
        Instant now = Instant.now();
        challenges.save(new LoginChallenge(user.id(), tokenHash, otpHash(tokenHash, otp), now.plus(props.otpTtl()),
                CurrentUser.clientIp().orElse(null), now));
        send(user.id(), mobile, otp);
        audit.recordLogin(user.id(), user.username(), LoginEvent.TWO_FACTOR_SENT, null);
        return new Started(token, Masking.last4(mobile), props.otpTtl().toSeconds());
    }

    /**
     * Checks the OTP of a challenge and returns the user id. A wrong OTP counts (the count must survive the rejected request,
     * hence noRollbackFor); {@code max-attempts} wrong ones lock the challenge and the user logs in again.
     */
    @Transactional(noRollbackFor = BusinessException.class)
    public Long verify(String challengeToken, String otp) {
        LoginChallenge c = challenges.findByTokenHash(sha256(challengeToken)).orElseThrow(TwoFactorService::invalid);
        if (c.getStatus() == LoginChallenge.Status.LOCKED) {
            throw locked();
        }
        if (c.getStatus() != LoginChallenge.Status.PENDING || c.isExpired(Instant.now())) {
            throw invalid();
        }
        if (!MessageDigest.isEqual(otpHash(c.getTokenHash(), otp).getBytes(StandardCharsets.UTF_8),
                c.getOtpHash().getBytes(StandardCharsets.UTF_8))) {
            c.wrongAttempt();
            if (c.getAttempts() >= props.maxAttempts()) {
                c.lock();
                audit.recordLogin(c.getUserId(), null, LoginEvent.TWO_FACTOR_LOCKED, null);
                throw locked();
            }
            audit.recordLogin(c.getUserId(), null, LoginEvent.TWO_FACTOR_FAILED, null);
            int left = props.maxAttempts() - c.getAttempts();
            throw new BusinessException(WRONG_OTP, "Incorrect verification code. " + left + " attempt(s) left.",
                    HttpStatus.UNAUTHORIZED);
        }
        c.use();
        return c.getUserId();
    }

    /** Sends a new OTP for the same login (the old one stops working), at most {@code max-resends} times. */
    @Transactional(noRollbackFor = BusinessException.class)
    public Started resend(String challengeToken) {
        LoginChallenge c = challenges.findByTokenHash(sha256(challengeToken)).orElseThrow(TwoFactorService::invalid);
        Instant now = Instant.now();
        if (c.getStatus() == LoginChallenge.Status.LOCKED) {
            throw locked();
        }
        if (c.getStatus() != LoginChallenge.Status.PENDING || c.isExpired(now)) {
            throw invalid();
        }
        if (c.getResends() >= props.maxResends()) {
            throw new BusinessException(RESEND_LIMIT, "A new code was already sent the maximum number of times. Log in again.",
                    HttpStatus.TOO_MANY_REQUESTS);
        }
        String mobile = mobileOf(c.getUserId());
        String otp = newOtp();
        c.resend(otpHash(c.getTokenHash(), otp), now.plus(props.otpTtl()));
        send(c.getUserId(), mobile, otp);
        audit.recordLogin(c.getUserId(), null, LoginEvent.TWO_FACTOR_SENT, "resend");
        return new Started(challengeToken, Masking.last4(mobile), props.otpTtl().toSeconds());
    }

    private String mobileOf(Long userId) {
        return users.findMobile(userId).filter(m -> !m.isBlank()).orElseThrow(() -> new BusinessException(NO_MOBILE,
                "No mobile number is registered for your account, so the verification code cannot be sent. Contact your administrator.",
                HttpStatus.UNPROCESSABLE_ENTITY));
    }

    private void send(Long userId, String mobile, String otp) {
        long minutes = Math.max(1, props.otpTtl().toMinutes());
        sms.send(mobile, props.dltTemplateId(), "Your SecureEdge login code is " + otp + ". It is valid for " + minutes
                + " minutes. Do not share it with anyone.", "2FA/" + userId);
    }

    private String newOtp() {
        return String.format("%06d", random.nextInt(1_000_000));
    }

    private String newToken() {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /** The OTP is hashed together with the challenge's token hash, so equal codes of two logins look different. */
    private static String otpHash(String tokenHash, String otp) {
        return sha256(tokenHash + ":" + otp);
    }

    private static String sha256(String raw) {
        return TokenService.sha256(raw);
    }

    private static BusinessException invalid() {
        return new BusinessException(INVALID, "The verification code has expired or was already used. Please log in again.",
                HttpStatus.UNAUTHORIZED);
    }

    private static BusinessException locked() {
        return new BusinessException(LOCKED, "Too many wrong verification codes. Please log in again.", HttpStatus.UNAUTHORIZED);
    }
}
