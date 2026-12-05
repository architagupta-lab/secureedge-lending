package in.secureedge.lending.platform.ai.api;

import java.math.BigDecimal;
import java.util.List;

/**
 * Typed AI outcome. {@link #isApplied()} is true only in ASSIST / AUTO with confidence at or above the threshold -
 * otherwise the caller takes its non-AI fallback. Reasons are always human-readable (Blueprint 16.8 explainability).
 */
public record AiResult<T>(AiFeature feature, AiMode mode, Status status, T value, BigDecimal confidence,
        List<String> reasons, Long inferenceId) {

    public enum Status {
        APPLIED, OFF, KILLED, SHADOW, LOW_CONFIDENCE, OUTSIDE_HOURS, NO_CONSENT, COST_LIMIT, BLOCKED_INPUT, ERROR
    }

    public boolean isApplied() {
        return status == Status.APPLIED;
    }

    public boolean isAuto() {
        return isApplied() && mode == AiMode.AUTO;
    }

    static <T> AiResult<T> notRun(AiFeature f, AiMode mode, Status status, String reason) {
        return new AiResult<>(f, mode, status, null, null, List.of(reason), null);
    }

    public static <T> AiResult<T> unavailable(AiFeature f, AiMode mode, Status status, String reason) {
        return notRun(f, mode, status, reason);
    }
}
