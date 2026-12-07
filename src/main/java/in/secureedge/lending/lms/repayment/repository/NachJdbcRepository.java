package in.secureedge.lending.lms.repayment.repository;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * SQL moved unchanged out of NachService: same statements, same parameters, same results.
 */
@Repository
@RequiredArgsConstructor
public class NachJdbcRepository {

    private final JdbcTemplate jdbc;

    public Map<String,Object> findLastPresentation(Long loanId, int installmentNo) {
        return jdbc.query("""
                    select attempt, status, presentation_date from lms_nach_presentation
                    where loan_account_id = ? and installment_no = ? order by attempt desc limit 1""", rs -> rs.next() ? Map.<String,
                            Object>of("attempt", rs.getInt(1), "status", rs.getString(2),
                            "date", rs.getDate(3).toLocalDate()) : null, loanId, installmentNo);
    }

    public Long upsertPresentation(Long loanId, int installmentNo, int attempt, String umrn, String mandateType, BigDecimal amount,
            LocalDate presentationDate) {
        return jdbc.queryForObject("""
                    insert into lms_nach_presentation (loan_account_id, installment_no, attempt, umrn, mandate_type, amount,
                      presentation_date, status) values (?, ?, ?, ?, ?, ?, ?, 'PRESENTED')
                    on conflict (loan_account_id, installment_no, attempt) do update set status = lms_nach_presentation.status
                    returning id""", Long.class, loanId, installmentNo, attempt, umrn, mandateType, amount, presentationDate);
    }

    public int updatePresentationBatchRef(String ack, Long id) {
        return jdbc.update("update lms_nach_presentation set batch_ref = ? where id = ?", ack, id);
    }

    public Map<String,Object> lockPresentation(Long presentationId) {
        return jdbc.query("""
                    select loan_account_id, installment_no, amount, presentation_date, status from lms_nach_presentation
                    where id = ? for update""", rs -> rs.next() ? Map.<String, Object>of("loan", rs.getLong(1), "inst",
                    rs.getInt(2), "amount", rs.getBigDecimal(3), "date", rs.getDate(4).toLocalDate(), "status",
                    rs.getString(5)) : null, presentationId);
    }

    public int markPresentationSuccess(String utr, Long receiptId, Long presentationId) {
        return jdbc.update("update lms_nach_presentation set status = 'SUCCESS', utr = ?, receipt_id = ?, responded_at = now() where id = ?", utr, receiptId,
                presentationId);
    }

    public int markPresentationBounced(String reasonCode, Long presentationId) {
        return jdbc.update("update lms_nach_presentation set status = 'BOUNCED', return_reason = ?, responded_at = now() where id = ?", reasonCode,
                presentationId);
    }

    public List<Map<String, Object>> findPresentedForResponse() {
        return jdbc.queryForList("""
                select p.id, p.loan_account_id, l.loan_no, p.installment_no, p.attempt, p.mandate_type, p.amount,
                       p.presentation_date, p.batch_ref
                from lms_nach_presentation p join lms_loan_account l on l.id = p.loan_account_id
                where p.status = 'PRESENTED' order by p.presentation_date, p.id limit 500""");
    }

    public List<Map<String, Object>> findPresentationsByLoanAccountId(Long loanId) {
        return jdbc.queryForList("""
                select id, installment_no, attempt, mandate_type, amount, presentation_date, status, return_reason, utr,
                       receipt_id, responded_at from lms_nach_presentation where loan_account_id = ? order by id desc""", loanId);
    }
}
