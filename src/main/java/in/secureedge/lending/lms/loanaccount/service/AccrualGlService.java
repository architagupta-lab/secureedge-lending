package in.secureedge.lending.lms.loanaccount.service;

import in.secureedge.lending.lms.loanaccount.model.LoanAccount;
import in.secureedge.lending.lms.loanaccount.repository.AccrualGlJdbcRepository;
import in.secureedge.lending.lms.loanaccount.repository.LoanAccountRepository;
import in.secureedge.lending.platform.accounting.api.AccountingApi;
import in.secureedge.lending.platform.accounting.api.AccountingApi.Line;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Month-end accrual GL (Blueprint 10.3). The EMI-due posting recognises interest income when an instalment falls due, so
 * interest earned between the last due date and the month-end would be missing from that month's income. At month-end it is
 * booked (Dr interest accrued, Cr interest income) and on the first EOD of the next month it is reversed, because the
 * instalment-due posting then books the whole instalment interest. The loan ledger is not touched: this is GL only.
 * NPA loans are skipped (their interest is not income: it goes to suspense and is recognised on cash).
 */
@Service
@RequiredArgsConstructor
public class AccrualGlService {

    private final AccrualGlJdbcRepository accruals;
    private final LoanAccountRepository loans;
    private final AccountingApi accounting;

    /** Books the accrued-not-due interest of one loan as at {@code asOf}; idempotent per loan and month-end. */
    @Transactional
    public void postMonthEnd(Long loanId, LocalDate asOf, LocalDate businessDate) {
        LoanAccount l = loans.findById(loanId).orElseThrow();
        if (l.isNpa()) {
            return;
        }
        BigDecimal amount = accruals.accruedNotDue(loanId, asOf).setScale(2, RoundingMode.HALF_UP);
        if (amount.signum() <= 0) {
            return;
        }
        String ref = "ACR-" + l.getLoanNo() + "-" + asOf;
        if (accruals.insertIfAbsent(loanId, l.getBranchId(), asOf, amount, ref, businessDate) == 0) {
            return;
        }
        accounting.post(ref, l.getBranchId(), asOf, List.of(Line.dr("INTEREST_ACCRUED", amount), Line.cr("INTEREST_INCOME", amount)));
    }

    /** Reverses one booked accrual on the business date; idempotent. */
    @Transactional
    public void reverse(Long accrualId, LocalDate businessDate) {
        var row = accruals.find(accrualId).orElseThrow();
        String ref = "ACRREV-" + row.txnRef().substring("ACR-".length());
        if (accruals.markReversed(accrualId, businessDate, ref) == 0) {
            return;
        }
        accounting.post(ref, row.branchId(), businessDate, List.of(Line.dr("INTEREST_INCOME", row.amount()),
                Line.cr("INTEREST_ACCRUED", row.amount())));
    }

    /** Ids of accruals from earlier months still to reverse (first EOD of a month). */
    @Transactional(readOnly = true)
    public List<Long> openAccrualIds(LocalDate businessDate) {
        return accruals.findOpenBefore(businessDate.withDayOfMonth(1));
    }

    @Transactional(readOnly = true)
    public Map<String, Object> summary(LocalDate asOf) {
        return accruals.summary(asOf);
    }
}
