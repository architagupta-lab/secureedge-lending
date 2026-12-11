package in.secureedge.lending.platform.security.config;

import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Staff second factor (task 42): after the password, an OTP is sent by SMS to the user's registered mobile and must be entered
 * before a session starts. Off by default; switch it on per environment ({@code TWO_FACTOR_ENABLED=true}) once every staff user has a mobile.
 *
 * @param roles        role codes that need the second factor; empty = every staff user
 * @param otpTtl       how long an OTP is valid
 * @param maxAttempts  wrong OTPs before the challenge is locked (the user logs in again)
 * @param maxResends   "send a new code" requests per login
 * @param dltTemplateId DLT template id of the OTP message
 */
@ConfigurationProperties(prefix = "secureedge.security.two-factor")
public record TwoFactorProperties(Boolean enabled, List<String> roles, Duration otpTtl, Integer maxAttempts, Integer maxResends,
        String dltTemplateId) {

    public TwoFactorProperties {
        enabled = enabled != null && enabled;
        roles = roles == null ? List.of() : roles.stream().filter(r -> r != null && !r.isBlank()).map(String::trim).toList();
        otpTtl = otpTtl == null ? Duration.ofMinutes(5) : otpTtl;
        maxAttempts = maxAttempts == null ? 3 : maxAttempts;
        maxResends = maxResends == null ? 3 : maxResends;
        dltTemplateId = dltTemplateId == null || dltTemplateId.isBlank() ? "DLT-STAFF-LOGIN-OTP-0001" : dltTemplateId;
        if (otpTtl.isZero() || otpTtl.isNegative() || maxAttempts < 1 || maxResends < 0) {
            throw new IllegalStateException("secureedge.security.two-factor: otp-ttl, max-attempts must be positive");
        }
    }
}
