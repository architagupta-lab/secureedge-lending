package in.secureedge.lending.lms.charges.repository;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** SQL for manual charge requests (lms_charge_request) and document copies issued (lms_document_issue). */
@Repository
@RequiredArgsConstructor
public class ChargeRequestJdbcRepository {

    private final JdbcTemplate jdbc;

    // ------------------------------------------------------------------ manual charges

    public Long insertRequest(Long loanId, String chargeCode, BigDecimal base, BigDecimal amount, BigDecimal gst, String reason,
            Long requestedBy) {
        return jdbc.queryForObject("""
                insert into lms_charge_request (loan_account_id, charge_code, base_amount, amount, gst, reason, status,
                  requested_by, requested_at) values (?, ?, ?, ?, ?, ?, 'REQUESTED', ?, now()) returning id""", Long.class,
                loanId, chargeCode, base, amount, gst, reason, requestedBy);
    }

    public boolean openRequestExists(Long loanId, String chargeCode) {
        Long n = jdbc.queryForObject("""
                select count(*) from lms_charge_request where loan_account_id = ? and charge_code = ? and status = 'REQUESTED'""",
                Long.class, loanId, chargeCode);
        return n != null && n > 0;
    }

    public Optional<Map<String, Object>> lockPendingRequest(Long id, Long loanId) {
        return jdbc.queryForList("""
                select * from lms_charge_request where id = ? and loan_account_id = ? and status = 'REQUESTED' for update""",
                id, loanId).stream().findFirst();
    }

    public void decideRequest(Long id, String status, Long decidedBy, String remarks, Long chargeId) {
        jdbc.update("""
                update lms_charge_request set status = ?, decided_by = ?, decided_at = now(), decision_remarks = ?, charge_id = ?
                where id = ?""", status, decidedBy, remarks, chargeId, id);
    }

    public Map<String, Object> getRequest(Long id) {
        return jdbc.queryForMap("select * from lms_charge_request where id = ?", id);
    }

    public List<Map<String, Object>> findRequests(Long loanId) {
        return jdbc.queryForList("select * from lms_charge_request where loan_account_id = ? order by id desc", loanId);
    }

    // ------------------------------------------------------------------ document copies

    public int countIssued(Long loanId, String documentType, String financialYear) {
        Integer n = jdbc.queryForObject("""
                select count(*) from lms_document_issue where loan_account_id = ? and document_type = ? and financial_year = ?""",
                Integer.class, loanId, documentType, financialYear);
        return n == null ? 0 : n;
    }

    public Long insertIssue(Long loanId, String documentType, String financialYear, int copyNo, boolean free, String chargeCode,
            BigDecimal fee, boolean collectAtCounter, String remarks, Long issuedBy, LocalDate issuedOn) {
        return jdbc.queryForObject("""
                insert into lms_document_issue (loan_account_id, document_type, financial_year, copy_no, free, charge_code,
                  fee_amount, collect_at_counter, remarks, issued_by, issued_on)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) returning id""", Long.class, loanId, documentType, financialYear, copyNo,
                free, chargeCode, fee, collectAtCounter, remarks, issuedBy, issuedOn);
    }

    public void linkIssueCharge(Long issueId, Long chargeId) {
        jdbc.update("update lms_document_issue set charge_id = ? where id = ?", chargeId, issueId);
    }

    public Map<String, Object> getIssue(Long id) {
        return jdbc.queryForMap("select * from lms_document_issue where id = ?", id);
    }

    public List<Map<String, Object>> findIssues(Long loanId) {
        return jdbc.queryForList("select * from lms_document_issue where loan_account_id = ? order by id desc", loanId);
    }
}
