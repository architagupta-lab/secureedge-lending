package in.secureedge.lending.platform.batch.api;

import java.time.LocalDate;
import java.util.List;

/**
 * One EOD step (Blueprint 13.1). Implemented by the owning module (e.g. lms.loanaccount InterestAccrualJob)
 * and discovered by the EOD runner, so batch never depends on business modules.
 * Rules: {@link #items} lists what to process; {@link #process} handles ONE item in its own transaction
 * and must be idempotent for the business date (re-running creates no duplicates).
 */
public interface EodJob {

    /** Position in the EOD sequence (Blueprint 13.1 numbering x 10 leaves room for new jobs). */
    int order();

    String name();

    List<Long> items(LocalDate businessDate);

    void process(Long itemId, LocalDate businessDate);

    /** The pre-check job: once it completes, the runner locks the day (no money postings, outbox paused). */
    default boolean locksDay() {
        return false;
    }
}
