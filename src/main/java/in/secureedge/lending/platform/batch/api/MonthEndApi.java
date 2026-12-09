package in.secureedge.lending.platform.batch.api;

import java.time.LocalDate;

/**
 * Month-end scheduling for EOD jobs (Blueprint 13.1b). One rule for every month-end job, so they all agree on which
 * month-end an EOD run works on.
 */
public interface MonthEndApi {

    /**
     * The month-end date the job must work on at this EOD, or null when it has nothing to do. That is the business date
     * itself on the last calendar day of the month; otherwise the previous month-end when the job did not run for it
     * (a holiday, an upgrade, a late start), so the first EOD of the next month catches up. It depends only on the EOD
     * history, so it is the same for the whole run and after a restart.
     */
    LocalDate asOf(String jobName, LocalDate businessDate);
}
