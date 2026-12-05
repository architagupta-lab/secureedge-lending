package in.secureedge.lending.platform.integration.service;

import in.secureedge.lending.platform.common.filter.TraceIdFilter;
import in.secureedge.lending.platform.integration.model.ApiCallLog;
import in.secureedge.lending.platform.integration.repository.ApiCallLogRepository;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Duration;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.slf4j.MDC;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Persists every external call in its own transaction, so the log survives even when the business
 * transaction rolls back, and records the metric integration_call_seconds{system,endpoint,status}
 * (Blueprint 11.1).
 */
@Component
@RequiredArgsConstructor
public class ApiCallLogger {

    private final ApiCallLogRepository logs;
    private final MeterRegistry metrics;

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Long log(String system, String endpoint, String referenceId, int attempt, String maskedRequest,
            String maskedResponse, Integer httpStatus, String outcome, String error, long latencyMs) {
        Timer.builder("integration_call_seconds")
                .tag("system", system).tag("endpoint", endpoint).tag("status", outcome)
                .register(metrics).record(Duration.ofMillis(latencyMs));
        return logs.save(ApiCallLog.builder()
                .system(system).endpoint(endpoint).referenceId(referenceId).attempt(attempt)
                .request(maskedRequest).response(maskedResponse).httpStatus(httpStatus)
                .outcome(outcome).errorMessage(error == null ? null : truncate(error))
                .latencyMs(latencyMs).traceId(MDC.get(TraceIdFilter.MDC_KEY)).at(Instant.now())
                .build()).getId();
    }

    private static String truncate(String s) {
        return s.length() <= 500 ? s : s.substring(0, 500);
    }
}
