package in.secureedge.lending.lms.loanaccount.repository;

import in.secureedge.lending.lms.loanaccount.model.HistoryRebuilder.AccrualRow;
import in.secureedge.lending.lms.loanaccount.model.HistoryRebuilder.Inst;
import in.secureedge.lending.lms.loanaccount.model.HistoryRebuilder.Movement;
import in.secureedge.lending.lms.loanaccount.model.HistoryRebuilder.Paid;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Value-dated facts and history rows the backdated recompute reads and rewrites (task 35). */
@Repository
@RequiredArgsConstructor
public class RecomputeJdbcRepository {

    private final JdbcTemplate jdbc;

    public List<Inst> installments(Long loanId) {
        return jdbc.query("""
                select installment_no, due_date, principal_due + interest_due from lms_installment_due
                where loan_account_id = ? order by installment_no""",
                (rs, i) -> new Inst(rs.getInt(1), rs.getDate(2).toLocalDate(), rs.getBigDecimal(3)), loanId);
    }

    /** Receipts (+) and their reversals (-) against instalments, by the receipt's value date. */
    public List<Paid> instalmentPayments(Long loanId) {
        return jdbc.query("""
                select installment_no, value_date, case when dr_cr = 'CR' then amount else -amount end
                from lms_ledger_entry
                where loan_account_id = ? and txn_type in ('RECEIPT', 'REVERSAL') and component in ('INTEREST', 'PRINCIPAL')
                  and installment_no is not null order by value_date, id""",
                (rs, i) -> new Paid(rs.getInt(1), rs.getDate(2).toLocalDate(), rs.getBigDecimal(3)), loanId);
    }

    public List<Movement> principalMovements(Long loanId) {
        return jdbc.query("""
                select value_date, case when dr_cr = 'DR' then amount else -amount end from lms_ledger_entry
                where loan_account_id = ? and component = 'PRINCIPAL' order by value_date, id""",
                (rs, i) -> new Movement(rs.getDate(1).toLocalDate(), rs.getBigDecimal(2)), loanId);
    }

    public List<LocalDate> dueDates(Long loanId) {
        return jdbc.queryForList("select due_date from lms_installment_due where loan_account_id = ? order by due_date",
                LocalDate.class, loanId);
    }

    public List<LocalDate> dpdHistoryDates(Long loanId, LocalDate from, LocalDate toExclusive) {
        return jdbc.queryForList("""
                select business_date from lms_dpd_history where loan_account_id = ? and business_date >= ? and business_date < ?
                order by business_date""", LocalDate.class, loanId, from, toExclusive);
    }

    public int updateDpdHistory(Long loanId, LocalDate date, int dpd, String bucket, BigDecimal overdue) {
        return jdbc.update("""
                update lms_dpd_history set dpd = ?, bucket = ?, overdue_amount = ?
                where loan_account_id = ? and business_date = ?
                  and (dpd <> ? or bucket <> ? or overdue_amount <> ?)""", dpd, bucket, overdue, loanId, date, dpd, bucket, overdue);
    }

    public List<AccrualRow> accrualRows(Long loanId) {
        return jdbc.query("""
                select id, accrual_date, rate, opening_principal, amount, cumulative from lms_interest_accrual
                where loan_account_id = ? order by accrual_date""",
                (rs, i) -> new AccrualRow(rs.getLong(1), rs.getDate(2).toLocalDate(), rs.getBigDecimal(3), rs.getBigDecimal(4),
                        rs.getBigDecimal(5), rs.getBigDecimal(6)), loanId);
    }

    public int updateAccrual(AccrualRow r) {
        return jdbc.update("update lms_interest_accrual set opening_principal = ?, amount = ?, cumulative = ? where id = ?",
                r.openingPrincipal(), r.amount(), r.cumulative(), r.id());
    }

    /** Restructure / reschedule / ROI reset / due-date change effective on or after the date (schedule no longer comparable). */
    public int modificationsOnOrAfter(Long loanId, LocalDate from) {
        Integer n = jdbc.queryForObject("select count(*) from lms_modification where loan_account_id = ? and effective_date >= ?",
                Integer.class, loanId, from);
        return n == null ? 0 : n;
    }

    /** Month-end accrual GL already posted for dates on or after {@code from} (a recomputed accrual needs a GL true-up). */
    public BigDecimal accrualGlPostedOnOrAfter(Long loanId, LocalDate from) {
        return jdbc.queryForObject("""
                select coalesce(sum(amount), 0) from lms_accrual_gl where loan_account_id = ? and as_of >= ?""",
                BigDecimal.class, loanId, from);
    }
}
