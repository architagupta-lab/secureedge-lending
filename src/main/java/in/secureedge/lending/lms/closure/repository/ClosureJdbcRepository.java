package in.secureedge.lending.lms.closure.repository;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * SQL moved unchanged out of ClosureService: same statements, same parameters, same results.
 */
@Repository
@RequiredArgsConstructor
public class ClosureJdbcRepository {

    private final JdbcTemplate jdbc;

    public Long countClosureByLoanAccountId(Long loanId) {
        return jdbc.queryForObject("select count(*) from lms_closure where loan_account_id = ?", Long.class, loanId);
    }

    public int insertClosure(Long loanId, LocalDate closedOn, String reason, Long id, BigDecimal excess, LocalDate releaseDue) {
        return jdbc.update("""
                insert into lms_closure (loan_account_id, closed_on, reason, noc_document_id, excess_refund,
                  documents_release_due) values (?, ?, ?, ?, ?, ?)""", loanId, closedOn, reason, id, excess, releaseDue);
    }

    public int markDocumentsReleased(LocalDate documentsReleasedOn, Long userId, String remarks, Long loanId) {
        return jdbc.update("""
                update lms_closure set documents_released_on = ?, released_by = ?, release_remarks = ?
                where loan_account_id = ? and documents_released_on is null""", documentsReleasedOn, userId, remarks, loanId);
    }

    public List<Map<String, Object>> findClosureByLoanAccountId(Long loanId) {
        return jdbc.queryForList("select * from lms_closure where loan_account_id = ?", loanId);
    }

    public Long findNocDocumentId(Long loanId) {
        return jdbc.query("select noc_document_id from lms_closure where loan_account_id = ?", rs -> rs.next() ? rs.getLong(1) : null, loanId);
    }
}
