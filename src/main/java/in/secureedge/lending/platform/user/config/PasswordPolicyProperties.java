package in.secureedge.lending.platform.user.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Blueprint 12.1 password policy; defaults match the blueprint and can be tightened per bank. */
@ConfigurationProperties(prefix = "secureedge.security.password")
public record PasswordPolicyProperties(
        Integer minLength, Integer maxAgeDays, Integer historySize, Integer maxFailedAttempts, Integer lockMinutes) {

    public PasswordPolicyProperties {
        minLength = minLength == null ? 8 : minLength;
        maxAgeDays = maxAgeDays == null ? 90 : maxAgeDays;
        historySize = historySize == null ? 5 : historySize;
        maxFailedAttempts = maxFailedAttempts == null ? 5 : maxFailedAttempts;
        lockMinutes = lockMinutes == null ? 30 : lockMinutes;
    }
}
