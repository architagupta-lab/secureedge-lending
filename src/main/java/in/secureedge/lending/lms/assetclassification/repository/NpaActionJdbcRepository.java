package in.secureedge.lending.lms.assetclassification.repository;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * SQL moved unchanged out of NpaActionService: same statements, same parameters, same results.
 */
@Repository
@RequiredArgsConstructor
public class NpaActionJdbcRepository {

    private final JdbcTemplate jdbc;

    public Long insertNpaAction(Long loanId, String action, String reason, Long userId) {
        return jdbc.queryForObject("""
                insert into lms_npa_action (loan_account_id, action, reason, requested_by, requested_at, status)
                values (?, ?, ?, ?, now(), 'REQUESTED') returning id""", Long.class, loanId, action, reason, userId);
    }

    public List<Map<String, Object>> findPendingNpaAction(Long requestId, Long loanId) {
        return jdbc.queryForList("select * from lms_npa_action where id = ? and loan_account_id = ? and status = 'REQUESTED'", requestId, loanId);
    }

    public BigDecimal getLatestProvision(Long loanId) {
        return jdbc.queryForObject("""
                    select coalesce((select provision from lms_provision where loan_account_id = ? order by as_of_date desc limit 1), 0)""", BigDecimal.class,
                            loanId);
    }

    public int markNpaActionApproved(Long userId, Long requestId) {
        return jdbc.update("update lms_npa_action set status = 'APPROVED', approved_by = ?, approved_at = now() where id = ?", userId, requestId);
    }

    public List<Map<String, Object>> findNpaActionByLoanAccountId(Long loanId) {
        return jdbc.queryForList("select * from lms_npa_action where loan_account_id = ? order by id desc", loanId);
    }
}
