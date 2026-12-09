package in.secureedge.lending.lms.recompute.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import in.secureedge.lending.lms.assetclassification.api.AssetQualityApi;
import in.secureedge.lending.lms.charges.api.ChargeApi;
import in.secureedge.lending.lms.loanaccount.api.LoanAccountApi;
import in.secureedge.lending.lms.loanaccount.api.LoanAccountApi.LoanView;
import in.secureedge.lending.lms.recompute.api.RecomputeApi;
import in.secureedge.lending.lms.recompute.repository.RecomputeRunJdbcRepository;
import in.secureedge.lending.platform.audit.api.AuditApi;
import in.secureedge.lending.platform.batch.api.BusinessDateService;
import in.secureedge.lending.platform.common.exception.NotFoundException;
import in.secureedge.lending.platform.common.security.UserContext;
import in.secureedge.lending.platform.security.api.DataScopeService;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Orchestrates the recompute in one transaction with the triggering posting, so a receipt and its corrected history
 * commit or roll back together: (1) DPD history + accrual rows + current DPD, (2) late-payment charges that would
 * not have been levied, (3) the borrower's current classification. Idempotent: running it again changes nothing.
 */
@Service
@RequiredArgsConstructor
public class BackdatedRecomputeService implements RecomputeApi {

    private static final String AUDIT = "LMS_RECOMPUTE";
    private static final Set<String> SERVICED = Set.of("ACTIVE", "OVERDUE", "NPA", "RESTRUCTURED");

    private final LoanAccountApi loans;
    private final ChargeApi charges;
    private final AssetQualityApi assetQuality;
    private final BusinessDateService businessDate;
    private final AuditApi audit;
    private final RecomputeRunJdbcRepository runs;
    private final DataScopeService dataScope;
    private final ObjectMapper json;

    @Value("${secureedge.lms.recompute.max-backdate-days:180}")
    private int maxBackdateDays;

    @Override
    @Transactional
    public Result recompute(Long loanId, LocalDate fromDate, String triggerType, String triggerRef, String reason, Long userId) {
        LocalDate today = businessDate.today();
        if (!fromDate.isBefore(today)) {
            return new Result(null, "NOT_BACKDATED", "Value date is not before the business date", Map.of());
        }
        LoanView loan = loans.lockForUpdate(loanId);
        String blocker = blocker(loan, fromDate, today);
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("fromDate", fromDate);
        if (blocker != null) {
            summary.put("blocker", blocker);
            Long id = runs.insert(loanId, fromDate, today, triggerType, triggerRef, "UNSUPPORTED", reason, toJson(summary), userId);
            audit.record(AUDIT, id, "UNSUPPORTED", null, summary);
            return new Result(id, "UNSUPPORTED", blocker, summary);
        }
        var before = Map.of("dpd", loan.dpd(), "assetClass", String.valueOf(loan.assetClass()), "status", loan.status());
        var rebuilt = loans.rebuildHistory(loanId, fromDate, today);
        var penal = charges.reassessPenal(loanId, loans.clearedOn(loanId), today, reason);
        assetQuality.classifyBorrower(loan.customerId(), today);
        LoanView after = loans.find(loanId).orElseThrow();
        summary.put("dpdRowsChanged", rebuilt.dpdRowsChanged());
        summary.put("accrualRowsChanged", rebuilt.accrualRowsChanged());
        summary.put("accrualDelta", rebuilt.accrualDelta());
        summary.put("accrualGlTrueUpRequired", rebuilt.accrualGlPosted().signum() > 0 && rebuilt.accrualDelta().signum() != 0);
        summary.put("penalCancelled", penal.cancelled());
        summary.put("penalNeedsReview", penal.needsReview());
        summary.put("dpdBefore", loan.dpd());
        summary.put("dpdAfter", after.dpd());
        summary.put("assetClassBefore", loan.assetClass());
        summary.put("assetClassAfter", after.assetClass());
        Long id = runs.insert(loanId, fromDate, today, triggerType, triggerRef, "DONE", reason, toJson(summary), userId);
        audit.record(AUDIT, id, "RECOMPUTED", before, summary);
        return new Result(id, "DONE", "Recomputed from " + fromDate, summary);
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> runs(Long loanId, UserContext user) {
        LoanView loan = loans.find(loanId).orElseThrow(() -> new NotFoundException("LMS-404", "Loan not found"));
        if (!dataScope.canAccessBranch(user, loan.branchId())) {
            throw new NotFoundException("LMS-404", "Loan not found");
        }
        return runs.list(loanId);
    }

    @Transactional(readOnly = true)
    public void requireAccess(Long loanId, UserContext user) {
        LoanView loan = loans.find(loanId).orElseThrow(() -> new NotFoundException("LMS-404", "Loan not found"));
        if (!dataScope.canAccessBranch(user, loan.branchId())) {
            throw new NotFoundException("LMS-404", "Loan not found");
        }
    }

    private String blocker(LoanView loan, LocalDate from, LocalDate today) {
        if (!SERVICED.contains(loan.status())) {
            return "Loan is " + loan.status() + ": only serviced loans are recomputed";
        }
        if (from.isBefore(today.minusDays(maxBackdateDays))) {
            return "Value date " + from + " is more than " + maxBackdateDays + " days before the business date";
        }
        return loans.recomputeBlocker(loan.id(), from).orElse(null);
    }

    private String toJson(Map<String, Object> m) {
        try {
            return json.writeValueAsString(m);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }
}
