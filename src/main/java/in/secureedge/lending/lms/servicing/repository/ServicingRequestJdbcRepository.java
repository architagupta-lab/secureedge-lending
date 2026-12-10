package in.secureedge.lending.lms.servicing.repository;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** SQL for due-date change requests (lms_due_date_change) and ROI reset records (lms_modification). */
@Repository
@RequiredArgsConstructor
public class ServicingRequestJdbcRepository {

    private final JdbcTemplate jdbc;

    // ------------------------------------------------------------------ due-date change

    public record DueDatePlan(int oldEmiDay, int newEmiDay, LocalDate oldNextDue, LocalDate newNextDue, long shiftDays,
            BigDecimal principal, BigDecimal interestAdjustment, BigDecimal firstInstalment, LocalDate oldMaturity,
            LocalDate newMaturity) {
    }

    public Long insertDueDateChange(Long loanId, DueDatePlan p, String reason, Long requestedBy) {
        return jdbc.queryForObject("""
                insert into lms_due_date_change (loan_account_id, old_emi_day, new_emi_day, old_next_due, new_next_due,
                  shift_days, principal, interest_adjustment, first_instalment, old_maturity, new_maturity, reason, status,
                  requested_by, requested_at)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'REQUESTED', ?, now()) returning id""", Long.class, loanId,
                p.oldEmiDay(), p.newEmiDay(), p.oldNextDue(), p.newNextDue(), p.shiftDays(), p.principal(),
                p.interestAdjustment(), p.firstInstalment(), p.oldMaturity(), p.newMaturity(), reason, requestedBy);
    }

    public boolean openDueDateChangeExists(Long loanId) {
        Long n = jdbc.queryForObject("select count(*) from lms_due_date_change where loan_account_id = ? and status = 'REQUESTED'",
                Long.class, loanId);
        return n != null && n > 0;
    }

    public Optional<Map<String, Object>> lockPendingDueDateChange(Long id, Long loanId) {
        return jdbc.queryForList("""
                select * from lms_due_date_change where id = ? and loan_account_id = ? and status = 'REQUESTED' for update""",
                id, loanId).stream().findFirst();
    }

    /** Approval stores the plan as executed on the approval date (it can differ from the preview). */
    public void approveDueDateChange(Long id, DueDatePlan p, LocalDate newMaturity, Long decidedBy, String remarks) {
        jdbc.update("""
                update lms_due_date_change set status = 'APPROVED', new_next_due = ?, shift_days = ?, principal = ?,
                  interest_adjustment = ?, first_instalment = ?, new_maturity = ?, decided_by = ?, decided_at = now(),
                  decision_remarks = ? where id = ?""", p.newNextDue(), p.shiftDays(), p.principal(), p.interestAdjustment(),
                p.firstInstalment(), newMaturity, decidedBy, remarks, id);
    }

    public void rejectDueDateChange(Long id, Long decidedBy, String remarks) {
        jdbc.update("""
                update lms_due_date_change set status = 'REJECTED', decided_by = ?, decided_at = now(), decision_remarks = ?
                where id = ?""", decidedBy, remarks, id);
    }

    public Map<String, Object> getDueDateChange(Long id) {
        return jdbc.queryForMap("select * from lms_due_date_change where id = ?", id);
    }

    public List<Map<String, Object>> findDueDateChanges(Long loanId) {
        return jdbc.queryForList("select * from lms_due_date_change where loan_account_id = ? order by id desc", loanId);
    }

    // ------------------------------------------------------------------ modifications

    public void insertModification(Long loanId, String type, LocalDate date, BigDecimal amount, BigDecimal oldEmi,
            BigDecimal newEmi, int oldTenure, int newTenure, BigDecimal oldRoi, BigDecimal newRoi, String reference,
            Long createdBy) {
        jdbc.update("""
                insert into lms_modification (loan_account_id, type, effective_date, amount, old_emi, new_emi, old_tenure,
                  new_tenure, old_roi, new_roi, reference, created_by) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
                loanId, type, date, amount, oldEmi, newEmi, oldTenure, newTenure, oldRoi, newRoi, reference, createdBy);
    }
}
