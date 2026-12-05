package in.secureedge.lending.platform.common.dto;

import in.secureedge.lending.platform.common.filter.TraceIdFilter;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import java.util.List;
import org.slf4j.MDC;

/**
 * Standard response envelope for every API (Blueprint 7.6).
 *
 * @param <T> payload type
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record ApiResponse<T>(
        boolean success,
        String code,
        String message,
        T data,
        List<FieldError> errors,
        String traceId,
        Instant timestamp) {

    public record FieldError(String field, String message) {
    }

    public static <T> ApiResponse<T> ok(T data) {
        return new ApiResponse<>(true, "OK", null, data, List.of(), MDC.get(TraceIdFilter.MDC_KEY), Instant.now());
    }

    public static <T> ApiResponse<T> error(String code, String message, List<FieldError> errors) {
        return new ApiResponse<>(false, code, message, null, errors == null ? List.of() : errors,
                MDC.get(TraceIdFilter.MDC_KEY), Instant.now());
    }
}
