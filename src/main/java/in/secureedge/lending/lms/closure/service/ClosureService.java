package in.secureedge.lending.lms.closure.service;

import in.secureedge.lending.lms.closure.api.ClosureApi;
import in.secureedge.lending.lms.loanaccount.api.LoanAccountApi;
import in.secureedge.lending.platform.audit.api.AuditApi;
import in.secureedge.lending.platform.batch.api.BusinessDateService;
import in.secureedge.lending.platform.batch.api.EodJob;
import in.secureedge.lending.platform.common.security.UserContext;
import in.secureedge.lending.platform.common.exception.BusinessException;
import in.secureedge.lending.platform.common.exception.NotFoundException;
import in.secureedge.lending.platform.customer.api.CustomerApi;
import in.secureedge.lending.platform.document.api.DocumentApi;
import in.secureedge.lending.platform.integration.api.MandatePort;
import in.secureedge.lending.platform.masters.api.MastersApi;
import in.secureedge.lending.platform.communication.api.CommunicationApi;
import in.secureedge.lending.platform.security.api.DataScopeService;
import in.secureedge.lending.platform.workflow.api.TaskApi;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Closure, NOC, mandate cancellation, refund + document-release tasks; EOD LoanClosureJob. */
@Service
@RequiredArgsConstructor
public class ClosureService implements ClosureApi, EodJob {

    private static final String AUDIT = "LMS_CLOSURE";

    private final LoanAccountApi loans;
    private final DocumentApi documents;
    private final CustomerApi customers;
    private final MastersApi masters;
    private final MandatePort mandates;
    private final CommunicationApi communication;
    private final TaskApi tasks;
    private final BusinessDateService businessDate;
    private final DataScopeService dataScope;
    private final AuditApi audit;
    private final JdbcTemplate jdbc;

    @Value("${secureedge.lms.document-release-days:30}")
    private int releaseDays;

    @Value("${secureedge.lms.document-release-penalty-per-day:5000}")
    private BigDecimal penaltyPerDay;

    @Value("${secureedge.bank.name:SecureEdge Demo Bank}")
    private String bankName;

    @Override
    @Transactional
    public void close(Long loanId, String reason, LocalDate date) {
        if (jdbc.queryForObject("select count(*) from lms_closure where loan_account_id = ?", Long.class, loanId) > 0) {
            return;
        }
        var l = loans.lockForUpdate(loanId);
        BigDecimal excess = loans.balances(loanId).excess();
        loans.close(loanId, date);
        var c = customers.findById(l.customerId()).orElseThrow();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("bankName", bankName);
        m.put("loanNo", l.loanNo());
        m.put("customerName", c.name());
        m.put("cif", c.cifNo());
        m.put("amount", l.sanctionedAmount());
        m.put("closedOn", date);
        m.put("reason", "FORECLOSED".equals(reason) ? "foreclosed by the borrower" : "repaid in full");
        m.put("branch", masters.findBranch(l.branchId()).orElseThrow().name());
        var noc = documents.generatePdf("LMS_LOAN", loanId, null, "NOC", "noc", m, "NOC-" + l.loanNo().replace('/', '-') + ".pdf");
        LocalDate releaseDue = date.plusDays(releaseDays);
        jdbc.update("""
                insert into lms_closure (loan_account_id, closed_on, reason, noc_document_id, excess_refund,
                  documents_release_due) values (?, ?, ?, ?, ?, ?)""", loanId, date, reason, noc.id(), excess, releaseDue);
        if (l.umrn() != null) {
            mandates.cancel(l.umrn(), l.loanNo() + "/CLOSE");
        }
        tasks.open("LMS_LOAN", loanId, l.loanNo(), "DOCUMENT_RELEASE", "OPERATIONS", null, l.branchId(),
                "Release original documents and remove charges by " + releaseDue + " (RBI: compensation after 30 days)");
        if (excess.signum() > 0) {
            tasks.open("LMS_LOAN_REFUND", loanId, l.loanNo(), "EXCESS_REFUND", "OPERATIONS", null, l.branchId(),
                    "Refund excess " + excess.toPlainString() + " to the borrower's verified account");
        }
        // Blueprint 16.4 closure: SMS, WhatsApp + e-mail with the NOC, document-return reminder, feedback
        communication.onEvent(CommunicationApi.Trigger.CLOSURE, loans.communicationFacts(loanId, date)
                .with(Map.of("releaseDue", releaseDue.toString())).withAttachments(List.of(noc.id())), "CLOSE-" + loanId);
        audit.record(AUDIT, loanId, "CLOSED", null, Map.of("reason", reason, "noc", noc.id(), "excess", excess,
                "releaseDue", releaseDue));
    }

    @Transactional
    public void documentsReleased(Long loanId, String remarks, UserContext user) {
        var l = loans.find(loanId).orElseThrow(() -> new NotFoundException("LMS-404", "Loan not found"));
        if (!dataScope.canAccessBranch(user, l.branchId())) {
            throw new NotFoundException("LMS-404", "Loan not found");
        }
        int n = jdbc.update("""
                update lms_closure set documents_released_on = ?, released_by = ?, release_remarks = ?
                where loan_account_id = ? and documents_released_on is null""", businessDate.today(), user.userId(), remarks, loanId);
        if (n == 0) {
            throw new BusinessException("CLS-101", "Loan is not closed or documents were already released");
        }
        tasks.close("LMS_LOAN", loanId, "DOCUMENTS_RELEASED", user.userId());
        audit.record(AUDIT, loanId, "DOCUMENTS_RELEASED", null, Map.of("remarks", remarks));
    }

    @Transactional(readOnly = true)
    public Map<String, Object> summary(Long loanId) {
        List<Map<String, Object>> rows = jdbc.queryForList("select * from lms_closure where loan_account_id = ?", loanId);
        if (rows.isEmpty()) {
            return Map.of("closed", false);
        }
        Map<String, Object> m = new LinkedHashMap<>(rows.get(0));
        LocalDate due = ((java.sql.Date) m.get("documents_release_due")).toLocalDate();
        LocalDate released = m.get("documents_released_on") == null ? null : ((java.sql.Date) m.get("documents_released_on")).toLocalDate();
        long delay = Math.max(0, ChronoUnit.DAYS.between(due, released == null ? businessDate.today() : released));
        m.put("closed", true);
        m.put("releaseDelayDays", delay);
        m.put("compensationDue", penaltyPerDay.multiply(BigDecimal.valueOf(delay)));
        return m;
    }

    public Long nocDocumentId(Long loanId) {
        return jdbc.query("select noc_document_id from lms_closure where loan_account_id = ?", rs -> rs.next() ? rs.getLong(1) : null, loanId);
    }

    // ------------------------------------------------------------------ EOD LoanClosureJob (after receipts / dues)

    @Override
    public int order() {
        return 65;
    }

    @Override
    public String name() {
        return "LoanClosureJob";
    }

    @Override
    public List<Long> items(LocalDate d) {
        return loans.servicedLoanIds();
    }

    @Override
    public void process(Long loanId, LocalDate d) {
        var b = loans.balances(loanId);
        if (b.principalOutstanding().signum() == 0 && b.interestDue().signum() == 0 && b.chargesDue().signum() == 0
                && b.principalDue().signum() == 0) {
            close(loanId, "NORMAL", d);
        }
    }
}
