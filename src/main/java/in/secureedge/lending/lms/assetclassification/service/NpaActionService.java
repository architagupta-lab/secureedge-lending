package in.secureedge.lending.lms.assetclassification.service;

import in.secureedge.lending.lms.charges.api.ChargeApi;
import in.secureedge.lending.lms.loanaccount.api.LoanAccountApi;
import in.secureedge.lending.lms.loanaccount.api.LoanAccountApi.LoanView;
import in.secureedge.lending.platform.accounting.api.AccountingApi;
import in.secureedge.lending.platform.accounting.api.AccountingApi.Line;
import in.secureedge.lending.platform.audit.api.AuditApi;
import in.secureedge.lending.platform.batch.api.BusinessDateService;
import in.secureedge.lending.platform.common.security.UserContext;
import in.secureedge.lending.platform.common.exception.AccessDeniedBusinessException;
import in.secureedge.lending.platform.common.exception.BusinessException;
import in.secureedge.lending.platform.common.exception.NotFoundException;
import in.secureedge.lending.platform.common.finance.AssetClassifier;
import in.secureedge.lending.platform.security.api.DataScopeService;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Manual LOSS identification and technical write-off, maker-checker (Blueprint 5.1.5). */
@Service
@RequiredArgsConstructor
public class NpaActionService {

    private static final String AUDIT = "LMS_NPA";

    private final LoanAccountApi loans;
    private final ChargeApi charges;
    private final AccountingApi accounting;
    private final BusinessDateService businessDate;
    private final DataScopeService dataScope;
    private final AuditApi audit;
    private final JdbcTemplate jdbc;

    @Transactional
    public Map<String, Object> request(Long loanId, String action, String reason, UserContext user) {
        LoanView l = visible(loanId, user);
        if (!AssetClassifier.isNpaClass(l.assetClass()) || "WRITTEN_OFF".equals(l.status()) || "CLOSED".equals(l.status())) {
            throw new BusinessException("NPA-101", "Only an NPA loan can be marked loss or written off");
        }
        if ("MARK_LOSS".equals(action) && "LOSS".equals(l.assetClass())) {
            throw new BusinessException("NPA-102", "Already classified as loss");
        }
        Long id = jdbc.queryForObject("""
                insert into lms_npa_action (loan_account_id, action, reason, requested_by, requested_at, status)
                values (?, ?, ?, ?, now(), 'REQUESTED') returning id""", Long.class, loanId, action, reason, user.userId());
        audit.record(AUDIT, id, action + "_REQUESTED", null, Map.of("loanNo", l.loanNo(), "reason", reason));
        return Map.of("requestId", id, "status", "REQUESTED");
    }

    @Transactional
    public Map<String, Object> approve(Long loanId, Long requestId, UserContext user) {
        businessDate.requireOpen(); // no money postings while EOD holds the day
        LoanView l = visible(loanId, user);
        Map<String, Object> r = jdbc.queryForList("select * from lms_npa_action where id = ? and loan_account_id = ? and status = 'REQUESTED'",
                requestId, loanId).stream().findFirst().orElseThrow(() -> new NotFoundException("NPA-404", "No pending request"));
        if (Objects.equals(((Number) r.get("requested_by")).longValue(), user.userId())) {
            throw new AccessDeniedBusinessException("NPA-103", "Maker-checker: the requester cannot approve");
        }
        LocalDate today = businessDate.today();
        String action = (String) r.get("action");
        Map<String, Object> result;
        if ("MARK_LOSS".equals(action)) {
            loans.applyClassification(loanId, "LOSS", l.npaDate(), today);
            result = Map.of("assetClass", "LOSS");
        } else {
            BigDecimal provision = jdbc.queryForObject("""
                    select coalesce((select provision from lms_provision where loan_account_id = ? order by as_of_date desc limit 1), 0)""",
                    BigDecimal.class, loanId);
            var w = loans.writeOff(loanId, today);
            charges.writeOffOpen(loanId);
            BigDecimal fromProvision = provision.min(w.principal());
            accounting.post("WOF-" + l.loanNo(), l.branchId(), today, List.of(
                    Line.dr("PROVISION_RESERVE", fromProvision),
                    Line.dr("WRITE_OFF_EXPENSE", w.principal().subtract(fromProvision).add(w.charges())),
                    Line.dr("INTEREST_SUSPENSE", w.interest()),
                    Line.cr("LOAN_PRINCIPAL", w.principal()),
                    Line.cr("INTEREST_RECEIVABLE", w.interest()),
                    Line.cr("CHARGE_RECEIVABLE", w.charges())));
            result = Map.of("writtenOffPrincipal", w.principal(), "interest", w.interest(), "charges", w.charges(),
                    "fromProvision", fromProvision);
        }
        jdbc.update("update lms_npa_action set status = 'APPROVED', approved_by = ?, approved_at = now() where id = ?",
                user.userId(), requestId);
        audit.record(AUDIT, requestId, action + "_APPROVED", null, result);
        return result;
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> list(Long loanId) {
        return jdbc.queryForList("select * from lms_npa_action where loan_account_id = ? order by id desc", loanId);
    }

    private LoanView visible(Long loanId, UserContext user) {
        LoanView l = loans.find(loanId).orElseThrow(() -> new NotFoundException("LMS-404", "Loan not found"));
        if (!dataScope.canAccessBranch(user, l.branchId())) {
            throw new NotFoundException("LMS-404", "Loan not found");
        }
        return l;
    }
}
