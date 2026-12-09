package in.secureedge.lending.lms.servicing.service;

import in.secureedge.lending.lms.loanaccount.api.LoanAccountApi;
import in.secureedge.lending.lms.loanaccount.api.LoanAccountApi.LoanView;
import in.secureedge.lending.lms.servicing.repository.ServicingRequestJdbcRepository;
import in.secureedge.lending.platform.audit.api.AuditApi;
import in.secureedge.lending.platform.batch.api.BusinessDateService;
import in.secureedge.lending.platform.common.exception.BusinessException;
import in.secureedge.lending.platform.common.exception.NotFoundException;
import in.secureedge.lending.platform.common.finance.EmiCalculator;
import in.secureedge.lending.platform.common.money.Money;
import in.secureedge.lending.platform.common.money.Rate;
import in.secureedge.lending.platform.common.security.UserContext;
import in.secureedge.lending.platform.product.api.ProductApi;
import in.secureedge.lending.platform.security.api.DataScopeService;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Floating-rate ROI reset (Blueprint 5.1.6 ROI_RESET, 10.2: a new schedule version, paid instalments never change).
 *
 * <p>New ROI = the APPROVED benchmark rate in force on the business date + the loan's spread. The spread is fixed on
 * the first reset as (loan ROI - benchmark rate in force on the disbursal date) and kept for the life of the loan.
 * Option CHANGE_EMI keeps the instalment count and recomputes the EMI; CHANGE_TENURE keeps the EMI and recomputes the
 * count (refused when the EMI no longer covers the interest, or the tenure would pass the product's maximum).
 */
@Service
@RequiredArgsConstructor
public class RoiResetService {

    private static final String AUDIT = "LMS_SERVICING";
    private static final Set<String> SERVICED = Set.of("ACTIVE", "OVERDUE", "NPA", "RESTRUCTURED");

    private final LoanAccountApi loans;
    private final ProductApi products;
    private final BusinessDateService businessDate;
    private final DataScopeService dataScope;
    private final AuditApi audit;
    private final ServicingRequestJdbcRepository repository;
    private final PlatformTransactionManager txManager;

    record Plan(LoanView loan, String benchmark, BigDecimal benchmarkRate, LocalDate rateEffectiveFrom, BigDecimal spread,
            boolean spreadNew, BigDecimal newRoi, String option, BigDecimal principal, BigDecimal newEmi, int oldRemaining,
            int newRemaining) {

        boolean changes() {
            return newRoi.compareTo(loan.roi()) != 0;
        }

        Map<String, Object> view(String result) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("loanId", loan.id());
            m.put("loanNo", loan.loanNo());
            m.put("result", result);
            m.put("benchmark", benchmark);
            m.put("benchmarkRate", benchmarkRate);
            m.put("rateEffectiveFrom", rateEffectiveFrom);
            m.put("spread", spread);
            m.put("oldRoi", loan.roi());
            m.put("newRoi", newRoi);
            m.put("option", option);
            m.put("principal", principal);
            m.put("oldEmi", loan.emi());
            m.put("newEmi", newEmi);
            m.put("oldRemainingInstallments", oldRemaining);
            m.put("newRemainingInstallments", newRemaining);
            return m;
        }
    }

    /** What a reset would do today; changes nothing. */
    @Transactional(readOnly = true)
    public Map<String, Object> preview(Long loanId, String option, UserContext user) {
        Plan p = plan(visible(loanId, user), option);
        return p.view(p.changes() ? "PREVIEW" : "NO_CHANGE");
    }

    /** Applies the reset to one loan (idempotent: a loan already at the new ROI returns NO_CHANGE). */
    @Transactional
    public Map<String, Object> apply(Long loanId, String option, UserContext user) {
        businessDate.requireOpen();
        visible(loanId, user);
        LoanView locked = loans.lockForUpdate(loanId);
        Plan p = plan(locked, option);
        if (!p.changes()) {
            return p.view("NO_CHANGE");
        }
        LocalDate today = businessDate.today();
        if (p.spreadNew()) {
            loans.fixSpread(loanId, p.spread());
        }
        loans.resetRoi(loanId, p.newRoi(), p.newEmi(), p.newRemaining(), today,
                "ROI_RESET " + p.benchmark() + " " + p.benchmarkRate().toPlainString() + " " + p.option());
        var f = loans.facts(loanId);
        int oldTenure = locked.tenureMonths();
        int newTenure = f.nextInstallmentNo() - 1 + p.newRemaining();
        repository.insertModification(loanId, "ROI_RESET_" + p.option(), today, p.principal(), locked.emi(), p.newEmi(),
                oldTenure, newTenure, locked.roi(), p.newRoi(), "BMR-" + p.rateEffectiveFrom(), user.userId());
        audit.record(AUDIT, loanId, "ROI_RESET", Map.of("roi", locked.roi(), "emi", locked.emi(), "tenure", oldTenure),
                Map.of("roi", p.newRoi(), "emi", p.newEmi(), "tenure", newTenure, "benchmarkRate", p.benchmarkRate()));
        return p.view("RESET");
    }

    /** Applies the reset to every serviced floating loan on {@code benchmark} in the user's scope; one loan per transaction. */
    public Map<String, Object> run(String benchmark, String option, UserContext user) {
        businessDate.requireOpen();
        if (products.benchmarkRate(benchmark, businessDate.today()).isEmpty()) {
            throw new BusinessException("ROI-102", "No approved " + benchmark + " rate in force on " + businessDate.today());
        }
        TransactionTemplate tx = new TransactionTemplate(txManager);
        int reset = 0;
        int unchanged = 0;
        List<Map<String, Object>> failed = new ArrayList<>();
        for (Long id : loans.floatingLoanIds(benchmark)) {
            LoanView l = loans.find(id).orElseThrow();
            if (!dataScope.canAccessBranch(user, l.branchId())) {
                continue;
            }
            try {
                Map<String, Object> r = tx.execute(s -> apply(id, option, user));
                if (r != null && "RESET".equals(r.get("result"))) {
                    reset++;
                } else {
                    unchanged++;
                }
            } catch (BusinessException e) {
                failed.add(Map.of("loanId", id, "loanNo", l.loanNo(), "code", e.getCode(), "message", e.getMessage()));
            }
        }
        Map<String, Object> summary = Map.of("benchmark", benchmark, "option", option, "reset", reset, "unchanged", unchanged,
                "failed", failed.size());
        tx.executeWithoutResult(s -> audit.record(AUDIT, null, "ROI_RESET_RUN", null, summary));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("benchmark", benchmark);
        out.put("businessDate", businessDate.today());
        out.put("reset", reset);
        out.put("unchanged", unchanged);
        out.put("failed", failed);
        return out;
    }

    private Plan plan(LoanView l, String option) {
        if (!SERVICED.contains(l.status())) {
            throw new BusinessException("SRV-100", "Loan is " + l.status());
        }
        var terms = loans.floatingTerms(l.id());
        if (!"FLOATING".equals(terms.interestType()) || terms.benchmark() == null) {
            throw new BusinessException("ROI-101", "Loan " + l.loanNo() + " is not a floating-rate loan");
        }
        LocalDate today = businessDate.today();
        var rate = products.benchmarkRate(terms.benchmark(), today).orElseThrow(() -> new BusinessException("ROI-102",
                "No approved " + terms.benchmark() + " rate in force on " + today));
        BigDecimal spread = terms.spread();
        boolean spreadNew = spread == null;
        if (spreadNew) {
            LocalDate disbursed = terms.disbursalDate();
            var atDisbursal = products.benchmarkRate(terms.benchmark(), disbursed).orElseThrow(() -> new BusinessException(
                    "ROI-103", "No approved " + terms.benchmark() + " rate on the disbursal date " + disbursed
                            + " - enter the rate history so the loan's spread can be fixed"));
            spread = l.roi().subtract(atDisbursal.rate());
        }
        BigDecimal newRoi = rate.rate().add(spread).setScale(6, RoundingMode.HALF_UP);
        if (newRoi.signum() <= 0) {
            throw new BusinessException("ROI-106", "Reset ROI would be " + newRoi.toPlainString() + "%");
        }
        var b = loans.balances(l.id());
        var f = loans.facts(l.id());
        if (f.remainingInstallments() < 1) {
            throw new BusinessException("SRV-115", "No future instalment left to reschedule");
        }
        BigDecimal principal = b.principalOutstanding().subtract(b.principalDue());
        var product = products.findEffective(l.productCode(), today).orElseThrow();
        Rate r = new Rate(newRoi);
        BigDecimal newEmi;
        int remaining;
        if ("CHANGE_TENURE".equals(option)) {
            newEmi = l.emi();
            BigDecimal monthlyInterest = principal.multiply(newRoi).divide(BigDecimal.valueOf(1200), 2, RoundingMode.HALF_UP);
            if (newEmi.compareTo(monthlyInterest) <= 0) {
                throw new BusinessException("ROI-104", "EMI " + newEmi.toPlainString()
                        + " no longer covers the monthly interest - use CHANGE_EMI");
            }
            remaining = EmiCalculator.tenureFor(Money.of(principal), r, Money.of(newEmi));
            int total = f.nextInstallmentNo() - 1 + remaining;
            if (total > product.maxTenureMonths()) {
                throw new BusinessException("ROI-105", "Tenure would become " + total + " months, above the product maximum "
                        + product.maxTenureMonths() + " - use CHANGE_EMI");
            }
        } else {
            remaining = f.remainingInstallments();
            newEmi = EmiCalculator.emi(Money.of(principal), r, remaining,
                    EmiCalculator.EmiRounding.valueOf(product.emiRounding())).amount();
        }
        return new Plan(l, terms.benchmark(), rate.rate(), rate.effectiveFrom(), spread, spreadNew, newRoi, option, principal,
                newEmi, f.remainingInstallments(), remaining);
    }

    private LoanView visible(Long loanId, UserContext user) {
        LoanView l = loans.find(loanId).orElseThrow(() -> new NotFoundException("LMS-404", "Loan not found"));
        if (!dataScope.canAccessBranch(user, l.branchId())) {
            throw new NotFoundException("LMS-404", "Loan not found");
        }
        return l;
    }
}
