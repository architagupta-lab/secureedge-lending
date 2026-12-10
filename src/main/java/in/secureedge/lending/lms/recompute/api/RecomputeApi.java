package in.secureedge.lending.lms.recompute.api;

import java.time.LocalDate;
import java.util.Map;

public interface RecomputeApi {

    /**
     * Recomputes the derived state of a loan from {@code fromDate} (a past value date). Does nothing when the date is not
     * before the business date. Never throws for an unsupported loan - the run is recorded as UNSUPPORTED.
     */
    Result recompute(Long loanId, LocalDate fromDate, String triggerType, String triggerRef, String reason, Long userId);

    /** @param status NOT_BACKDATED, DONE or UNSUPPORTED */
    record Result(Long runId, String status, String message, Map<String, Object> summary) {
    }
}
