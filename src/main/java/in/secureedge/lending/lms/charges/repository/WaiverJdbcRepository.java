package in.secureedge.lending.lms.charges.repository;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** SQL for charge waivers (lms_waiver) and the charge list of a loan. */
@Repository
@RequiredArgsConstructor
public class WaiverJdbcRepository {

    private static final String WAIVER_COLUMNS = """
            w.id, w.loan_account_id, w.charge_id, c.charge_code, w.amount, w.gst_part, w.reason, w.status,
            w.requested_by, w.requested_at, w.decided_by, w.decided_at, w.decision_remarks, w.value_date""";

    private final JdbcTemplate jdbc;

    public Long insert(Long loanId, Long chargeId, BigDecimal amount, BigDecimal gstPart, String reason, Long requestedBy) {
        return jdbc.queryForObject("""
                insert into lms_waiver (loan_account_id, charge_id, amount, gst_part, reason, status, requested_by, requested_at)
                values (?, ?, ?, ?, ?, 'REQUESTED', ?, now()) returning id""", Long.class, loanId, chargeId, amount, gstPart,
                reason, requestedBy);
    }

    public boolean openRequestExists(Long chargeId) {
        Long n = jdbc.queryForObject("select count(*) from lms_waiver where charge_id = ? and status = 'REQUESTED'", Long.class,
                chargeId);
        return n != null && n > 0;
    }

    /** Locks the request row so two checkers cannot decide it twice. */
    public Optional<Map<String, Object>> lockPending(Long waiverId, Long loanId) {
        return jdbc.queryForList("""
                select * from lms_waiver where id = ? and loan_account_id = ? and status = 'REQUESTED' for update""",
                waiverId, loanId).stream().findFirst();
    }

    public void decide(Long waiverId, String status, Long decidedBy, String remarks, LocalDate valueDate) {
        jdbc.update("""
                update lms_waiver set status = ?, decided_by = ?, decided_at = now(), decision_remarks = ?, value_date = ?
                where id = ?""", status, decidedBy, remarks, valueDate, waiverId);
    }

    public Map<String, Object> get(Long waiverId) {
        return jdbc.queryForMap("select " + WAIVER_COLUMNS + """
                 from lms_waiver w join lms_charge c on c.id = w.charge_id
                where w.id = ?""", waiverId);
    }

    public List<Map<String, Object>> findByLoan(Long loanId) {
        return jdbc.queryForList("select " + WAIVER_COLUMNS + """
                 from lms_waiver w join lms_charge c on c.id = w.charge_id
                where w.loan_account_id = ? order by w.id desc""", loanId);
    }

    public List<Map<String, Object>> charges(Long loanId) {
        return jdbc.queryForList("""
                select id, charge_code, levied_on, amount, gst, paid, waived, amount + gst - paid - waived as outstanding, status
                from lms_charge where loan_account_id = ? order by levied_on desc, id desc""", loanId);
    }
}
