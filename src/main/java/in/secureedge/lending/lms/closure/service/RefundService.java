package in.secureedge.lending.lms.closure.service;

import in.secureedge.lending.lms.loanaccount.api.LoanAccountApi;
import in.secureedge.lending.platform.audit.api.AuditApi;
import in.secureedge.lending.platform.common.security.UserContext;
import in.secureedge.lending.platform.common.exception.BusinessException;
import in.secureedge.lending.platform.common.exception.NotFoundException;
import in.secureedge.lending.platform.integration.api.OutboxApi;
import in.secureedge.lending.platform.security.api.DataScopeService;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Refund of excess held on a closed loan (Blueprint 5.1.7): request -> CBS payout via outbox (RefundHandler). */
@Service
@RequiredArgsConstructor
public class RefundService {

    private final in.secureedge.lending.platform.batch.api.BusinessDateService businessDate;
    private final LoanAccountApi loans;
    private final OutboxApi outbox;
    private final DataScopeService dataScope;
    private final AuditApi audit;
    private final JdbcTemplate jdbc;

    @Transactional
    public Map<String, Object> request(Long loanId, String key, UserContext user) {
        var existing = jdbc.queryForList("select * from lms_refund where idempotency_key = ?", key);
        if (!existing.isEmpty()) {
            return existing.get(0);
        }
        businessDate.requireOpen(); // no money postings while EOD holds the day
        var l = loans.lockForUpdate(loanId);
        if (!dataScope.canAccessBranch(user, l.branchId())) {
            throw new NotFoundException("LMS-404", "Loan not found");
        }
        if (!"CLOSED".equals(l.status())) {
            throw new BusinessException("RFD-101", "Excess is refunded after closure");
        }
        BigDecimal excess = loans.balances(loanId).excess();
        if (excess.signum() <= 0) {
            throw new BusinessException("RFD-102", "No excess to refund");
        }
        if (jdbc.queryForObject("select count(*) from lms_refund where loan_account_id = ? and status = 'INITIATED'", Long.class, loanId) > 0) {
            throw new BusinessException("RFD-103", "A refund is already in progress");
        }
        Long id = jdbc.queryForObject("""
                insert into lms_refund (loan_account_id, amount, status, idempotency_key, requested_by, requested_at)
                values (?, ?, 'INITIATED', ?, ?, now()) returning id""", Long.class, loanId, excess, key, user.userId());
        outbox.enqueue(RefundHandler.EVENT, "LMS_REFUND", id, "{\"refundId\":" + id + "}");
        audit.record("LMS_REFUND", id, "REQUESTED", null, Map.of("loanNo", l.loanNo(), "amount", excess));
        return jdbc.queryForMap("select * from lms_refund where id = ?", id);
    }

    public List<Map<String, Object>> list(Long loanId) {
        return jdbc.queryForList("select id, amount, status, utr, requested_at, completed_at from lms_refund where loan_account_id = ? order by id desc",
                loanId);
    }
}
