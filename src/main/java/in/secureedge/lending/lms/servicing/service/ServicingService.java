package in.secureedge.lending.lms.servicing.service;

import in.secureedge.lending.lms.charges.api.ChargeApi;
import in.secureedge.lending.lms.closure.api.ClosureApi;
import in.secureedge.lending.lms.loanaccount.api.LoanAccountApi;
import in.secureedge.lending.lms.loanaccount.api.LoanAccountApi.LoanView;
import in.secureedge.lending.lms.repayment.api.RepaymentApi;
import in.secureedge.lending.platform.audit.api.AuditApi;
import in.secureedge.lending.platform.batch.api.BusinessDateService;
import in.secureedge.lending.platform.common.security.UserContext;
import in.secureedge.lending.platform.common.exception.BusinessException;
import in.secureedge.lending.platform.common.exception.NotFoundException;
import in.secureedge.lending.platform.common.finance.EmiCalculator;
import in.secureedge.lending.platform.common.finance.ForeclosureCalculator;
import in.secureedge.lending.platform.common.money.Money;
import in.secureedge.lending.platform.common.money.Rate;
import in.secureedge.lending.platform.product.api.ProductApi;
import in.secureedge.lending.platform.security.api.DataScopeService;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Foreclosure and part-prepayment. */
@Service
@RequiredArgsConstructor
public class ServicingService {

    private static final String AUDIT = "LMS_SERVICING";

    private final LoanAccountApi loans;
    private final ChargeApi charges;
    private final RepaymentApi repayment;
    private final ClosureApi closure;
    private final ProductApi products;
    private final BusinessDateService businessDate;
    private final DataScopeService dataScope;
    private final AuditApi audit;
    private final JdbcTemplate jdbc;

    @Value("${secureedge.sanction.gst-percent:18}")
    private BigDecimal gstPercent;

    @Transactional
    public Map<String, Object> quote(Long loanId, UserContext user) {
        LoanView l = visible(loanId, user);
        requireServiced(l);
        LocalDate today = businessDate.today();
        ForeclosureCalculator.Quote q = compute(l, today);
        Long id = jdbc.queryForObject("""
                insert into lms_foreclosure_quote (loan_account_id, quote_date, principal, dues, charges, interest_days,
                  broken_interest, foreclosure_charge, foreclosure_gst, excess, total, charge_waived, status, created_by)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'ISSUED', ?) returning id""", Long.class, loanId, today,
                q.principal(), q.dues(), q.charges(), q.interestDays(), q.brokenInterest(), q.foreclosureCharge(),
                q.foreclosureGst(), q.excess(), q.total(), q.chargeWaivedByRegulation(), user.userId());
        audit.record(AUDIT, loanId, "FORECLOSURE_QUOTE", null, Map.of("quoteId", id, "total", q.total()));
        return quoteView(id);
    }

    /** Executes a quote of today: receipt -> charges + dues by appropriation -> foreclosure charge, interest, principal -> close. */
    @Transactional
    public Map<String, Object> foreclose(Long loanId, Long quoteId, BigDecimal amount, String mode, String externalRef,
            String key, UserContext user) {
        LoanView l = visible(loanId, user);
        Map<String, Object> q = quoteView(quoteId);
        if (!loanId.equals(((Number) q.get("loan_account_id")).longValue()) || !"ISSUED".equals(q.get("status"))) {
            throw new BusinessException("SRV-101", "Quote is not open for this loan");
        }
        LocalDate today = businessDate.today();
        if (!today.equals(((java.sql.Date) q.get("quote_date")).toLocalDate())) {
            throw new BusinessException("SRV-102", "Quote is valid only on " + q.get("quote_date") + " - take a fresh quote");
        }
        BigDecimal total = (BigDecimal) q.get("total");
        if (amount.compareTo(total) < 0) {
            throw new BusinessException("SRV-103", "Amount is less than the foreclosure amount " + total.toPlainString());
        }
        loans.lockForUpdate(loanId);
        BigDecimal fc = (BigDecimal) q.get("foreclosure_charge");
        if (fc.signum() > 0) {
            charges.levy(loanId, l.productCode(), "FORECLOSURE_CHARGE", "FCL:" + quoteId, (BigDecimal) q.get("principal"), today);
        }
        BigDecimal interest = (BigDecimal) q.get("broken_interest");
        String ref = "FCL" + quoteId;
        var r = repayment.receive(loanId, amount, mode, today, externalRef, key, user);
        BigDecimal principalLeft = loans.balances(loanId).principalOutstanding().subtract(loans.balances(loanId).principalDue());
        loans.bookBrokenInterest(loanId, ref, interest, today);
        loans.settleFromExcess(loanId, ref, today, interest, principalLeft);
        closure.close(loanId, "FORECLOSED", today);
        jdbc.update("update lms_foreclosure_quote set status = 'USED', receipt_id = ? where id = ?", r.receiptId(), quoteId);
        jdbc.update("""
                insert into lms_modification (loan_account_id, type, effective_date, amount, old_emi, new_emi, old_tenure,
                  new_tenure, reference, created_by) values (?, 'FORECLOSURE', ?, ?, ?, null, ?, null, ?, ?)""",
                loanId, today, amount, l.emi(), l.tenureMonths(), r.receiptNo(), user.userId());
        audit.record(AUDIT, loanId, "FORECLOSED", null, Map.of("quoteId", quoteId, "amount", amount, "receipt", r.receiptNo()));
        Map<String, Object> out = new LinkedHashMap<>(quoteView(quoteId));
        out.put("receiptNo", r.receiptNo());
        return out;
    }

    /** Part-prepayment (no dues pending): charge (if any) + principal reduction + new schedule version. */
    @Transactional
    public Map<String, Object> prepay(Long loanId, BigDecimal amount, String option, String key, UserContext user) {
        LoanView l = visible(loanId, user);
        requireServiced(l);
        var b = loans.balances(loanId);
        if (b.principalDue().signum() > 0 || b.interestDue().signum() > 0 || b.chargesDue().signum() > 0) {
            throw new BusinessException("SRV-104", "Clear the dues before a part-prepayment");
        }
        LocalDate today = businessDate.today();
        var p = products.findEffective(l.productCode(), today).orElseThrow();
        boolean waived = "FLOATING".equals(p.interestType());
        BigDecimal chargePct = waived ? BigDecimal.ZERO : products.findCharge(l.productCode(), "PREPAYMENT_CHARGE")
                .map(c -> c.value()).orElse(BigDecimal.ZERO);
        BigDecimal charge = amount.multiply(chargePct).divide(BigDecimal.valueOf(100), 0, java.math.RoundingMode.HALF_UP);
        BigDecimal gst = products.findCharge(l.productCode(), "PREPAYMENT_CHARGE").map(c -> c.gstApplicable()).orElse(false)
                ? charge.multiply(gstPercent).divide(BigDecimal.valueOf(100), 2, java.math.RoundingMode.HALF_UP) : BigDecimal.ZERO;
        BigDecimal principalPart = amount.subtract(charge).subtract(gst);
        if (principalPart.compareTo(b.principalOutstanding()) >= 0) {
            throw new BusinessException("SRV-105", "Amount clears the loan - use foreclosure instead");
        }
        if (principalPart.compareTo(l.emi()) < 0) {
            throw new BusinessException("SRV-106", "Part-prepayment must be at least one EMI");
        }
        if (charge.signum() > 0) {
            // same base as the figure shown above: the charge is a percentage of the amount prepaid
            charges.levy(loanId, l.productCode(), "PREPAYMENT_CHARGE", "PRE:" + key, amount, today);
        }
        var r = repayment.receive(loanId, amount, "PREPAYMENT", today, null, key, user);
        if (r.replay()) {
            return Map.of("receiptNo", r.receiptNo(), "replay", true);
        }
        loans.settleFromExcess(loanId, "PRE" + r.receiptId(), today, BigDecimal.ZERO, r.toExcess());
        var f = loans.facts(loanId);
        BigDecimal newPrincipal = loans.balances(loanId).principalOutstanding();
        Rate rate = new Rate(l.roi());
        BigDecimal newEmi;
        int remaining;
        if ("REDUCE_EMI".equals(option)) {
            remaining = f.remainingInstallments();
            newEmi = EmiCalculator.emi(Money.of(newPrincipal), rate, remaining,
                    EmiCalculator.EmiRounding.valueOf(p.emiRounding())).amount();
        } else {
            newEmi = l.emi();
            remaining = EmiCalculator.tenureFor(Money.of(newPrincipal), rate, Money.of(newEmi));
        }
        loans.reschedule(loanId, newEmi, remaining, "PART_PREPAYMENT " + option);
        jdbc.update("""
                insert into lms_modification (loan_account_id, type, effective_date, amount, old_emi, new_emi, old_tenure,
                  new_tenure, reference, created_by) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""", loanId,
                "PART_PREPAYMENT_" + option, today, r.toExcess(), l.emi(), newEmi, l.tenureMonths(),
                f.nextInstallmentNo() - 1 + remaining, r.receiptNo(), user.userId());
        audit.record(AUDIT, loanId, "PART_PREPAYMENT", Map.of("emi", l.emi(), "tenure", l.tenureMonths()),
                Map.of("emi", newEmi, "remaining", remaining, "principalPaid", r.toExcess(), "charge", charge, "gst", gst));
        return Map.of("receiptNo", r.receiptNo(), "principalReduced", r.toExcess(), "charge", charge.add(gst),
                "newEmi", newEmi, "remainingInstallments", remaining, "replay", false);
    }

    // ------------------------------------------------------------------ restructuring (maker-checker)

    /** Request with preview: overdue interest capitalised, new EMI on the new terms. */
    @Transactional
    public Map<String, Object> requestRestructure(Long loanId, BigDecimal roi, int amortising, int interestOnly, String reason,
            UserContext user) {
        LoanView l = visible(loanId, user);
        if (!java.util.Set.of("ACTIVE", "OVERDUE", "NPA").contains(l.status())) {
            throw new BusinessException("SRV-108", "Only an active, overdue or NPA loan can be restructured (current: " + l.status() + ")");
        }
        if (interestOnly < 0 || interestOnly > 6 || amortising < 1) {
            throw new BusinessException("SRV-109", "Interest-only months 0-6 and at least one amortising instalment");
        }
        BigDecimal newRoi = roi == null ? l.roi() : roi;
        var b = loans.balances(loanId);
        BigDecimal principal = b.principalOutstanding().add(b.interestDue());
        var p = products.findEffective(l.productCode(), businessDate.today()).orElseThrow();
        BigDecimal emi = EmiCalculator.emi(Money.of(principal), new Rate(newRoi), amortising,
                EmiCalculator.EmiRounding.valueOf(p.emiRounding())).amount();
        Long id = jdbc.queryForObject("""
                insert into lms_restructure_request (loan_account_id, roi, amortising_installments, interest_only_months, reason,
                  principal_after, preview_emi, requested_by, requested_at, status)
                values (?, ?, ?, ?, ?, ?, ?, ?, now(), 'REQUESTED') returning id""", Long.class, loanId, newRoi, amortising,
                interestOnly, reason, principal, emi, user.userId());
        audit.record(AUDIT, loanId, "RESTRUCTURE_REQUESTED", null, Map.of("requestId", id, "emi", emi, "reason", reason));
        return jdbc.queryForMap("select * from lms_restructure_request where id = ?", id);
    }

    /** Approve (checker != maker): execute, downgrade a standard account to sub-standard (RBI), record the change. */
    @Transactional
    public Map<String, Object> approveRestructure(Long loanId, Long requestId, UserContext user) {
        businessDate.requireOpen(); // no money postings while EOD holds the day
        LoanView l = visible(loanId, user);
        Map<String, Object> r = jdbc.queryForList("""
                select * from lms_restructure_request where id = ? and loan_account_id = ? and status = 'REQUESTED'""",
                requestId, loanId).stream().findFirst().orElseThrow(() -> new NotFoundException("SRV-404", "No pending request"));
        if (java.util.Objects.equals(((Number) r.get("requested_by")).longValue(), user.userId())) {
            throw new in.secureedge.lending.platform.common.exception.AccessDeniedBusinessException("SRV-110",
                    "Maker-checker: the requester cannot approve the restructure");
        }
        LocalDate today = businessDate.today();
        var p = products.findEffective(l.productCode(), today).orElseThrow();
        BigDecimal emi = loans.restructure(loanId, (BigDecimal) r.get("roi"), ((Number) r.get("amortising_installments")).intValue(),
                ((Number) r.get("interest_only_months")).intValue(), p.emiRounding(), today);
        if (!in.secureedge.lending.platform.common.finance.AssetClassifier.isNpaClass(l.assetClass())) {
            loans.applyClassification(loanId, "SUB_STANDARD", today, today);
        }
        jdbc.update("update lms_restructure_request set status = 'APPROVED', approved_by = ?, approved_at = now() where id = ?",
                user.userId(), requestId);
        jdbc.update("""
                insert into lms_modification (loan_account_id, type, effective_date, amount, old_emi, new_emi, old_tenure,
                  new_tenure, reference, created_by) values (?, 'RESTRUCTURE', ?, ?, ?, ?, ?, ?, ?, ?)""",
                loanId, today, r.get("principal_after"), l.emi(), emi, l.tenureMonths(),
                loans.find(loanId).orElseThrow().tenureMonths(), "RSTREQ-" + requestId, user.userId());
        audit.record(AUDIT, loanId, "RESTRUCTURED", Map.of("emi", l.emi(), "assetClass", l.assetClass()),
                Map.of("emi", emi, "requestId", requestId));
        return Map.of("newEmi", emi, "loan", loans.find(loanId).orElseThrow());
    }

    public java.util.List<Map<String, Object>> restructureRequests(Long loanId) {
        return jdbc.queryForList("select * from lms_restructure_request where loan_account_id = ? order by id desc", loanId);
    }

    public java.util.List<Map<String, Object>> modifications(Long loanId) {
        return jdbc.queryForList("select * from lms_modification where loan_account_id = ? order by id desc", loanId);
    }

    // ------------------------------------------------------------------ internals

    private ForeclosureCalculator.Quote compute(LoanView l, LocalDate date) {
        var b = loans.balances(l.id());
        var f = loans.facts(l.id());
        var p = products.findEffective(l.productCode(), date).orElseThrow();
        BigDecimal pct = products.findCharge(l.productCode(), "FORECLOSURE_CHARGE").map(c -> c.value()).orElse(BigDecimal.ZERO);
        BigDecimal notDue = b.principalOutstanding().subtract(b.principalDue());
        BigDecimal dues = b.principalDue().add(b.interestDue());
        LocalDate from = f.lastDueDate() != null ? f.lastDueDate() : f.disbursalDate();
        return ForeclosureCalculator.quote(new ForeclosureCalculator.Input(notDue, dues, b.chargesDue(), b.excess(), l.roi(),
                from, date, "FLOATING".equals(p.interestType()), true, pct, gstPercent));
    }

    private Map<String, Object> quoteView(Long id) {
        return jdbc.queryForList("select * from lms_foreclosure_quote where id = ?", id).stream().findFirst()
                .orElseThrow(() -> new NotFoundException("SRV-404", "Quote not found"));
    }

    private LoanView visible(Long loanId, UserContext user) {
        LoanView l = loans.find(loanId).orElseThrow(() -> new NotFoundException("LMS-404", "Loan not found"));
        if (!dataScope.canAccessBranch(user, l.branchId())) {
            throw new NotFoundException("LMS-404", "Loan not found");
        }
        return l;
    }

    private static void requireServiced(LoanView l) {
        if (!java.util.Set.of("ACTIVE", "OVERDUE", "NPA", "RESTRUCTURED").contains(l.status())) {
            throw new BusinessException("SRV-100", "Loan is " + l.status());
        }
    }
}
