package in.secureedge.lending.lms.closure.repository;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * SQL moved unchanged out of RefundHandler, RefundService: same statements, same parameters, same results.
 */
@Repository
@RequiredArgsConstructor
public class RefundJdbcRepository {

    private final JdbcTemplate jdbc;

    public Map<String, Object> getRefundByIdForUpdate(Long refundId) {
        return jdbc.queryForMap("select * from lms_refund where id = ? for update", refundId);
    }

    public int markRefundSuccess(String utr, Long refundId) {
        return jdbc.update("update lms_refund set status = 'SUCCESS', utr = ?, completed_at = now() where id = ?", utr, refundId);
    }

    public int clearClosureExcessRefund(Long loanId) {
        return jdbc.update("update lms_closure set excess_refund = 0 where loan_account_id = ?", loanId);
    }

    public int markRefundFailed(String lastError, Long refundId) {
        return jdbc.update("update lms_refund set status = 'FAILED', failure_reason = ? where id = ? and status = 'INITIATED'", lastError, refundId);
    }

    public List<Map<String, Object>> findRefundByIdempotencyKey(String key) {
        return jdbc.queryForList("select * from lms_refund where idempotency_key = ?", key);
    }

    public Long countInitiatedRefunds(Long loanId) {
        return jdbc.queryForObject("select count(*) from lms_refund where loan_account_id = ? and status = 'INITIATED'", Long.class, loanId);
    }

    public Long insertRefund(Long loanId, BigDecimal excess, String key, Long userId) {
        return jdbc.queryForObject("""
                insert into lms_refund (loan_account_id, amount, status, idempotency_key, requested_by, requested_at)
                values (?, ?, 'INITIATED', ?, ?, now()) returning id""", Long.class, loanId, excess, key, userId);
    }

    public Map<String, Object> getRefundById(Long id) {
        return jdbc.queryForMap("select * from lms_refund where id = ?", id);
    }

    public List<Map<String, Object>> findRefundByLoanAccountId(Long loanId) {
        return jdbc.queryForList("select id, amount, status, utr, requested_at, completed_at from lms_refund where loan_account_id = ? order by id desc",
                loanId);
    }
}
