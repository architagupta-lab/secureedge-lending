package in.secureedge.lending.platform.batch.api;

import java.time.LocalDate;
import java.util.List;

public interface EodApi {

    /** Runs EOD for the current business date and rolls it. Restartable: completed jobs are skipped. */
    Result run(String triggeredBy);

    record Result(LocalDate businessDate, LocalDate nextBusinessDate, String status, List<JobResult> jobs) {
    }

    record JobResult(String job, String status, int processed, int failed, long millis) {
    }

    /** Ops override after a failed EOD: unlocks the day for postings (audited, reason mandatory). See the runbook. */
    void reopenDay(String reason, String username);
}
