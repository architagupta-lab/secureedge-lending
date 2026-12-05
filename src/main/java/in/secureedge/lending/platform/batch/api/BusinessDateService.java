package in.secureedge.lending.platform.batch.api;

import java.time.LocalDate;

/**
 * The bank's accounting date. It changes only when EOD completes (BusinessDateRollJob), so it can
 * differ from the calendar date. Business logic must use this, never LocalDate.now()
 * (Blueprint 5.4; enforced by ArchUnit).
 */
public interface BusinessDateService {

    LocalDate today();

    /** True while EOD holds the day (after the pre-check, until the date rolls or ops reopens it). */
    boolean isLocked();

    /** Money postings call this first: refused with BAT-102 while the day is locked for EOD (Blueprint 13.1 #1). */
    default void requireOpen() {
        if (isLocked()) {
            throw new in.secureedge.lending.platform.common.exception.BusinessException("BAT-102",
                    "End of day is in progress for " + today() + " - try again after it completes",
                    org.springframework.http.HttpStatus.CONFLICT);
        }
    }
}
