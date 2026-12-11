package in.secureedge.lending.platform.integration.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Circuit breaker for calls to outside systems (Blueprint 7.4 rule 13, task 45). When the failure rate over the last
 * {@code slidingWindowSize} calls reaches {@code failureRateThreshold} percent (and at least {@code minimumCalls} were made),
 * further calls are refused at once for {@code waitInOpen}; then {@code halfOpenCalls} trial calls decide whether it closes.
 * Only transport failures count (timeouts, connection errors, 5xx, 429): an answer such as "PAN not found" is a healthy call.
 *
 * @param enabled false = breakers never open (retry still applies)
 */
@ConfigurationProperties(prefix = "secureedge.integration.circuit-breaker")
public record CircuitBreakerProperties(Boolean enabled, Integer failureRateThreshold, Integer slidingWindowSize,
        Integer minimumCalls, Duration waitInOpen, Integer halfOpenCalls) {

    public CircuitBreakerProperties {
        enabled = enabled == null || enabled;
        failureRateThreshold = failureRateThreshold == null ? 50 : failureRateThreshold;
        slidingWindowSize = slidingWindowSize == null ? 20 : slidingWindowSize;
        minimumCalls = minimumCalls == null ? 10 : minimumCalls;
        waitInOpen = waitInOpen == null ? Duration.ofSeconds(30) : waitInOpen;
        halfOpenCalls = halfOpenCalls == null ? 3 : halfOpenCalls;
        if (failureRateThreshold < 1 || failureRateThreshold > 100 || slidingWindowSize < 1 || minimumCalls < 1 || halfOpenCalls < 1
                || waitInOpen.isZero() || waitInOpen.isNegative()) {
            throw new IllegalStateException("secureedge.integration.circuit-breaker has an invalid value");
        }
    }
}
