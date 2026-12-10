package in.secureedge.lending.lms.loanaccount.service;

import in.secureedge.lending.lms.loanaccount.api.LoanAccountApi.HistoryRebuild;
import in.secureedge.lending.lms.loanaccount.config.LmsProperties;
import in.secureedge.lending.lms.loanaccount.model.HistoryRebuilder;
import in.secureedge.lending.lms.loanaccount.model.HistoryRebuilder.AccrualRow;
import in.secureedge.lending.lms.loanaccount.model.HistoryRebuilder.Day;
import in.secureedge.lending.lms.loanaccount.repository.LoanAccountJdbcRepository;
import in.secureedge.lending.lms.loanaccount.repository.RecomputeJdbcRepository;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Rewrites the derived history of a loan from a past value date (task 35): DPD history rows and interest accrual
 * rows are re-derived from value-dated ledger facts. The ledger, receipts and frozen report snapshots are never touched.
 */
@Service
@RequiredArgsConstructor
@EnableConfigurationProperties(LmsProperties.class)
public class HistoryRebuildService {

    private final RecomputeJdbcRepository repo;
    private final LoanAccountJdbcRepository loanJdbc;
    private final LmsProperties props;

    /** Why the loan cannot be recomputed automatically, or empty when it can. */
    @Transactional(readOnly = true)
    public Optional<String> blocker(Long loanId, LocalDate from) {
        int mods = repo.modificationsOnOrAfter(loanId, from);
        if (mods > 0) {
            return Optional.of("Loan has " + mods + " restructure / reschedule / ROI reset / due-date change on or after "
                    + from + ": the schedule changed in between and needs a manual recompute");
        }
        return Optional.empty();
    }

    @Transactional
    public HistoryRebuild rebuild(Long loanId, LocalDate from, LocalDate today) {
        var insts = repo.installments(loanId);
        var paid = repo.instalmentPayments(loanId);
        int dpdRows = 0;
        for (LocalDate d : repo.dpdHistoryDates(loanId, from, today)) {
            Day day = HistoryRebuilder.dpdOn(d, insts, paid, props.dpdTolerance());
            if (repo.updateDpdHistory(loanId, d, day.dpd(), loanJdbc.findDpdBucketFor(day.dpd()), day.overdue()) > 0) {
                dpdRows++;
            }
        }
        List<AccrualRow> before = repo.accrualRows(loanId);
        List<AccrualRow> after = HistoryRebuilder.reaccrue(before, repo.principalMovements(loanId), repo.dueDates(loanId), from);
        int accrualRows = 0;
        BigDecimal delta = BigDecimal.ZERO;
        for (int i = 0; i < before.size(); i++) {
            AccrualRow b = before.get(i);
            AccrualRow a = after.get(i);
            if (b.amount().compareTo(a.amount()) != 0 || b.cumulative().compareTo(a.cumulative()) != 0
                    || b.openingPrincipal().compareTo(a.openingPrincipal()) != 0) {
                repo.updateAccrual(a);
                accrualRows++;
                delta = delta.add(a.amount().subtract(b.amount()));
            }
        }
        return new HistoryRebuild(dpdRows, accrualRows, delta, repo.accrualGlPostedOnOrAfter(loanId, from));
    }

    @Transactional(readOnly = true)
    public Map<Integer, LocalDate> clearedOn(Long loanId) {
        return HistoryRebuilder.clearedOn(repo.installments(loanId), repo.instalmentPayments(loanId));
    }
}
