package in.secureedge.lending.platform.security.config;

import java.time.Duration;
import java.util.Locale;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Staff sessions (Blueprint 12.1, task 42). {@code maxConcurrent}: logins a user may hold at the same time, 0 = no limit.
 * {@code onLimit}: {@code evict-oldest} (a new login ends the oldest one) or {@code reject} (the new login is refused until
 * another session ends). {@code idleTimeout}: a session with no request for this long is ended. {@code touchInterval}: how
 * often activity is written (a request within this time of the last write does not hit the database again).
 */
@ConfigurationProperties(prefix = "secureedge.security.session")
public record SessionProperties(Integer maxConcurrent, String onLimit, Duration idleTimeout, Duration touchInterval) {

    public SessionProperties {
        maxConcurrent = maxConcurrent == null ? 1 : maxConcurrent;
        onLimit = onLimit == null || onLimit.isBlank() ? "evict-oldest" : onLimit.trim().toLowerCase(Locale.ROOT);
        idleTimeout = idleTimeout == null ? Duration.ofMinutes(15) : idleTimeout;
        touchInterval = touchInterval == null ? Duration.ofSeconds(30) : touchInterval;
        if (maxConcurrent < 0) {
            throw new IllegalStateException("secureedge.security.session.max-concurrent must be >= 0");
        }
        if (!onLimit.equals("evict-oldest") && !onLimit.equals("reject")) {
            throw new IllegalStateException("secureedge.security.session.on-limit must be 'evict-oldest' or 'reject'");
        }
        if (idleTimeout.isZero() || idleTimeout.isNegative() || touchInterval.isNegative()) {
            throw new IllegalStateException("secureedge.security.session idle-timeout must be positive");
        }
    }

    public boolean rejectOnLimit() {
        return "reject".equals(onLimit);
    }
}
