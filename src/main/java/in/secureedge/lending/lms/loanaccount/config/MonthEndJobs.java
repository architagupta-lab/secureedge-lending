package in.secureedge.lending.lms.loanaccount.config;

import in.secureedge.lending.lms.loanaccount.model.LoanAccount.Status;
import in.secureedge.lending.lms.loanaccount.service.AccrualGlService;
import in.secureedge.lending.lms.loanaccount.service.LoanAccountService;
import in.secureedge.lending.platform.batch.api.EodJob;
import in.secureedge.lending.platform.batch.api.MonthEndApi;
import java.time.LocalDate;
import java.util.EnumSet;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Month-end interest GL (Blueprint 10.3, 13.1b; the blueprint's InterestGlCapitalisationJob): MonthEndAccrualGlJob books
 * the interest accrued but not yet due; AccrualReversalJob reverses it on the first EOD of the next month. Both run before
 * the GL posting job (#10) so their entries reach CBS the same night.
 */
@Configuration
@RequiredArgsConstructor
class MonthEndJobs {

    static final String ACCRUAL_JOB = "MonthEndAccrualGlJob";
    private static final EnumSet<Status> ACCRUING = EnumSet.of(Status.ACTIVE, Status.OVERDUE, Status.PARTIALLY_DISBURSED,
            Status.RESTRUCTURED);

    private final AccrualGlService accrualGl;
    private final LoanAccountService loans;
    private final MonthEndApi monthEnd;
    /** The month-end of the current run, found once per EOD run instead of once per loan. */
    private final java.util.concurrent.atomic.AtomicReference<java.util.Map.Entry<LocalDate, LocalDate>> accrualAsOf =
            new java.util.concurrent.atomic.AtomicReference<>();

    private LocalDate accrualAsOf(LocalDate d, boolean refresh) {
        var cached = accrualAsOf.get();
        if (refresh || cached == null || !cached.getKey().equals(d)) {
            cached = new java.util.AbstractMap.SimpleEntry<>(d, monthEnd.asOf(ACCRUAL_JOB, d));
            accrualAsOf.set(cached);
        }
        return cached.getValue();
    }

    @Bean
    EodJob monthEndAccrualGlJob() {
        return new EodJob() {
            @Override
            public int order() {
                return 80;
            }

            @Override
            public String name() {
                return ACCRUAL_JOB;
            }

            @Override
            public List<Long> items(LocalDate d) {
                return accrualAsOf(d, true) == null ? List.of() : loans.loansIn(ACCRUING);
            }

            @Override
            public void process(Long loanId, LocalDate d) {
                accrualGl.postMonthEnd(loanId, accrualAsOf(d, false), d);
            }
        };
    }

    @Bean
    EodJob accrualReversalJob() {
        return new EodJob() {
            @Override
            public int order() {
                return 85;
            }

            @Override
            public String name() {
                return "AccrualReversalJob";
            }

            @Override
            public List<Long> items(LocalDate d) {
                return accrualGl.openAccrualIds(d);
            }

            @Override
            public void process(Long accrualId, LocalDate d) {
                accrualGl.reverse(accrualId, d);
            }
        };
    }
}
