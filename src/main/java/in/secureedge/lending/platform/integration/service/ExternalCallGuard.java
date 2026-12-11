package in.secureedge.lending.platform.integration.service;

import in.secureedge.lending.platform.integration.config.CircuitBreakerProperties;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * One circuit breaker per outside system or API (Resilience4j), shared by every real adapter. Usage around one attempt:
 * <pre>
 *   CircuitBreaker cb = guard.breaker("VERIFYEDGE:/execute/pan-plus");
 *   if (!guard.permit(cb)) { ... answer "unavailable" without calling out ... }
 *   try { call(); guard.success(cb, nanos); } catch (RuntimeException e) { guard.failure(cb, nanos, e); throw e; }
 * </pre>
 * Every permitted call must be reported with {@code success} or {@code failure}. State changes are logged and exposed as the
 * metric {@code secureedge_circuit_breaker_state} (0 closed, 1 open, 2 half-open, 3 other).
 */
@Component
@EnableConfigurationProperties(CircuitBreakerProperties.class)
public class ExternalCallGuard {

    private static final Logger log = LoggerFactory.getLogger(ExternalCallGuard.class);

    private final CircuitBreakerProperties props;
    private final CircuitBreakerRegistry registry;
    private final MeterRegistry meters;
    private final Set<String> metered = ConcurrentHashMap.newKeySet();

    @Autowired
    public ExternalCallGuard(CircuitBreakerProperties props, ObjectProvider<MeterRegistry> meters) {
        this(props, meters.getIfAvailable());
    }

    public ExternalCallGuard(CircuitBreakerProperties props, MeterRegistry meters) {
        this.props = props;
        this.meters = meters;
        this.registry = CircuitBreakerRegistry.of(CircuitBreakerConfig.custom()
                .failureRateThreshold(props.failureRateThreshold())
                .slidingWindowSize(props.slidingWindowSize())
                .minimumNumberOfCalls(props.minimumCalls())
                .waitDurationInOpenState(props.waitInOpen())
                .permittedNumberOfCallsInHalfOpenState(props.halfOpenCalls())
                .build());
    }

    /** Guard with the default settings and no metrics (tests, adapters built by hand). */
    public static ExternalCallGuard defaults() {
        return new ExternalCallGuard(new CircuitBreakerProperties(null, null, null, null, null, null), (MeterRegistry) null);
    }

    public CircuitBreaker breaker(String name) {
        CircuitBreaker cb = registry.circuitBreaker(name);
        if (metered.add(name)) {
            cb.getEventPublisher().onStateTransition(e -> log.warn("Circuit breaker {} changed state: {}", name, e.getStateTransition()));
            if (meters != null) {
                Gauge.builder("secureedge.circuit.breaker.state", cb, c -> switch (c.getState()) {
                    case CLOSED -> 0;
                    case OPEN -> 1;
                    case HALF_OPEN -> 2;
                    default -> 3;
                }).tag("name", name).register(meters);
            }
        }
        return cb;
    }

    /** True when the call may go out; false = the breaker is open, answer "unavailable" without calling. */
    public boolean permit(CircuitBreaker cb) {
        return !props.enabled() || cb.tryAcquirePermission();
    }

    public void success(CircuitBreaker cb, long elapsedNanos) {
        if (props.enabled()) {
            cb.onSuccess(elapsedNanos, TimeUnit.NANOSECONDS);
        }
    }

    public void failure(CircuitBreaker cb, long elapsedNanos, Throwable cause) {
        if (props.enabled()) {
            cb.onError(elapsedNanos, TimeUnit.NANOSECONDS, cause);
        }
    }
}
