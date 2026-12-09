package in.secureedge.lending.platform.batch.service;

import in.secureedge.lending.platform.batch.api.MonthEndApi;
import in.secureedge.lending.platform.batch.repository.EodJdbcRepository;
import java.time.LocalDate;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** {@link MonthEndApi} on the EOD job history (bat_job_run). */
@Service
@RequiredArgsConstructor
class MonthEndService implements MonthEndApi {

    private final EodJdbcRepository eod;

    @Override
    public LocalDate asOf(String jobName, LocalDate businessDate) {
        return decide(businessDate, () -> eod.countCompletedRuns(jobName, businessDate.withDayOfMonth(1).minusDays(1), businessDate));
    }

    /** Pure rule; {@code earlierRuns} is only asked when the date is not itself a month-end. */
    static LocalDate decide(LocalDate businessDate, java.util.function.LongSupplier earlierRuns) {
        if (businessDate.getDayOfMonth() == businessDate.lengthOfMonth()) {
            return businessDate;
        }
        LocalDate previousEnd = businessDate.withDayOfMonth(1).minusDays(1);
        return earlierRuns.getAsLong() == 0 ? previousEnd : null;
    }
}
