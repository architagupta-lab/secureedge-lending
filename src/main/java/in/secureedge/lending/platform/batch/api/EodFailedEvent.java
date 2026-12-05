package in.secureedge.lending.platform.batch.api;

import java.time.LocalDate;

/** Published when an EOD run stops or crashes; the notification module alerts operations (Blueprint 13.1). */
public record EodFailedEvent(LocalDate businessDate, String summary) {
}
