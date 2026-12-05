package in.secureedge.lending.lms.loanaccount.config;

import in.secureedge.lending.lms.loanaccount.service.LoanAccountService;

import in.secureedge.lending.lms.loanaccount.model.LoanAccount.Status;
import in.secureedge.lending.platform.batch.api.EodJob;
import java.time.LocalDate;
import java.util.EnumSet;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** EOD steps owned by the loan account (Blueprint 13.1 #2 InstallmentDue, #4 InterestAccrual, #6 DpdCalculation). */
@Configuration
@RequiredArgsConstructor
class LoanEodJobs {

    private static final EnumSet<Status> SERVICED = EnumSet.of(Status.ACTIVE, Status.OVERDUE, Status.NPA, Status.RESTRUCTURED);
    private static final EnumSet<Status> ACCRUING = EnumSet.of(Status.ACTIVE, Status.OVERDUE, Status.PARTIALLY_DISBURSED,
            Status.RESTRUCTURED);

    private final LoanAccountService loans;

    @Bean
    EodJob installmentDueJob() {
        return job(20, "InstallmentDueJob", SERVICED, (id, d) -> loans.raiseDues(id, d));
    }

    @Bean
    EodJob interestAccrualJob() {
        return job(40, "InterestAccrualJob", ACCRUING, loans::accrue);
    }

    @Bean
    EodJob dpdCalculationJob() {
        return job(60, "DpdCalculationJob", SERVICED, loans::updateDpd);
    }

    private EodJob job(int order, String name, EnumSet<Status> statuses, java.util.function.BiConsumer<Long, LocalDate> work) {
        return new EodJob() {
            @Override
            public int order() {
                return order;
            }

            @Override
            public String name() {
                return name;
            }

            @Override
            public List<Long> items(LocalDate businessDate) {
                return loans.loansIn(statuses);
            }

            @Override
            public void process(Long itemId, LocalDate businessDate) {
                work.accept(itemId, businessDate);
            }
        };
    }
}
