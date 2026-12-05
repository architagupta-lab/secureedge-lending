package in.secureedge.lending.lms.assetclassification.config;

import in.secureedge.lending.lms.assetclassification.service.AssetQualityService;

import in.secureedge.lending.lms.loanaccount.api.LoanAccountApi;
import in.secureedge.lending.platform.batch.api.EodJob;
import java.time.LocalDate;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

/** EOD #7 AssetClassificationJob (per borrower) and month-end ProvisioningJob (Blueprint 13.1 / 13.1b). */
@Configuration
@RequiredArgsConstructor
class AssetQualityJobs {

    private final AssetQualityService service;
    private final LoanAccountApi loans;
    private final JdbcTemplate jdbc;

    @Bean
    EodJob assetClassificationJob() {
        return new EodJob() {
            @Override
            public int order() {
                return 70;
            }

            @Override
            public String name() {
                return "AssetClassificationJob";
            }

            @Override
            public List<Long> items(LocalDate d) {
                return loans.servicedCustomerIds();
            }

            @Override
            public void process(Long customerId, LocalDate d) {
                service.classifyBorrower(customerId, d);
            }
        };
    }

    /**
     * Runs on the last calendar day of the month; if that day was a holiday (no EOD), the first EOD of the next
     * month catches up as of the previous month-end. Idempotent per loan + as-of date.
     */
    @Bean
    EodJob provisioningJob() {
        return new EodJob() {
            @Override
            public int order() {
                return 75;
            }

            @Override
            public String name() {
                return "ProvisioningJob";
            }

            @Override
            public List<Long> items(LocalDate d) {
                LocalDate asOf = asOf(d);
                return asOf == null ? List.of() : loans.servicedLoanIds();
            }

            @Override
            public void process(Long loanId, LocalDate d) {
                service.provision(loanId, asOf(d));
            }

            /**
             * Stable for the whole run and restart-safe (depends only on EOD history, never on the rows this job
             * writes): month-end itself, or - on the first EOD after a month-end that had no EOD (holiday, or the
             * system was upgraded / started after it) - a catch-up as of that month-end.
             */
            private LocalDate asOf(LocalDate d) {
                if (d.getDayOfMonth() == d.lengthOfMonth()) {
                    return d;
                }
                LocalDate prevEnd = d.withDayOfMonth(1).minusDays(1);
                Long earlierRuns = jdbc.queryForObject("""
                        select count(*) from bat_job_run where job_name = 'ProvisioningJob'
                        and business_date >= ? and business_date < ? and status like 'COMPLETED%'""", Long.class, prevEnd, d);
                Long loansThen = jdbc.queryForObject(
                        "select count(*) from lms_disbursal where status = 'SUCCESS' and value_date <= ?", Long.class, prevEnd);
                return earlierRuns == 0 && loansThen > 0 ? prevEnd : null;
            }
        };
    }
}
