package in.secureedge.lending.lms.loanaccount.repository;

import java.math.BigDecimal;
import java.sql.Date;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** SQL for the month-end accrual GL (lms_accrual_gl) and the accrued-not-due interest it books. */
@Repository
@RequiredArgsConstructor
public class AccrualGlJdbcRepository {

    /** A booked month-end accrual. */
    public record Row(Long id, Long loanAccountId, Long branchId, LocalDate asOf, BigDecimal amount, String txnRef) {
    }

    private final JdbcTemplate jdbc;

    /**
     * Interest accrued after the last instalment due on or before {@code asOf}, up to {@code asOf}, for every calendar day.
     * The daily accrual runs only on business days, so a day without a row (a holiday) carries the amount of the row before
     * it; otherwise a month-end after a weekend would book too little. Before the first instalment falls due, the accrual
     * since disbursal is all not yet due: the broken-period interest is part of the first instalment, not booked earlier.
     */
    public BigDecimal accruedNotDue(Long loanId, LocalDate asOf) {
        Date d = Date.valueOf(asOf);
        return jdbc.queryForObject("""
                select coalesce(sum(a.amount * (coalesce(a.next_date, cast(? as date) + 1) - a.accrual_date)), 0)
                from (select amount, accrual_date, lead(accrual_date) over (order by accrual_date) as next_date
                      from lms_interest_accrual
                      where loan_account_id = ? and accrual_date <= ?
                        and accrual_date > coalesce((select max(due_date) from lms_installment_due
                                                     where loan_account_id = ? and due_date <= ?), date '1900-01-01')) a""",
                BigDecimal.class, d, loanId, d, loanId, d);
    }

    /** Returns 1 when this loan's month-end accrual is recorded now, 0 when it already was (restart). */
    public int insertIfAbsent(Long loanId, Long branchId, LocalDate asOf, BigDecimal amount, String txnRef, LocalDate postedOn) {
        return jdbc.update("""
                insert into lms_accrual_gl (loan_account_id, branch_id, as_of, amount, txn_ref, posted_on)
                values (?, ?, ?, ?, ?, ?) on conflict (loan_account_id, as_of) do nothing""",
                loanId, branchId, Date.valueOf(asOf), amount, txnRef, Date.valueOf(postedOn));
    }

    /** Accruals booked in an earlier month that are not reversed yet. */
    public List<Long> findOpenBefore(LocalDate monthStart) {
        return jdbc.queryForList("select id from lms_accrual_gl where reversed_on is null and as_of < ? order by id", Long.class,
                Date.valueOf(monthStart));
    }

    public Optional<Row> find(Long id) {
        return jdbc.query("select id, loan_account_id, branch_id, as_of, amount, txn_ref from lms_accrual_gl where id = ?",
                (rs, i) -> new Row(rs.getLong(1), rs.getLong(2), rs.getLong(3), rs.getDate(4).toLocalDate(), rs.getBigDecimal(5),
                        rs.getString(6)), id).stream().findFirst();
    }

    /** Marks the accrual reversed; 0 when it was already (so the reversal is never posted twice). */
    public int markReversed(Long id, LocalDate on, String reversalRef) {
        return jdbc.update("update lms_accrual_gl set reversed_on = ?, reversal_ref = ? where id = ? and reversed_on is null",
                Date.valueOf(on), reversalRef, id);
    }

    public Map<String, Object> summary(LocalDate asOf) {
        return jdbc.queryForMap("""
                select count(*) as loans, coalesce(sum(amount), 0) as booked,
                       count(*) filter (where reversed_on is not null) as reversed_loans,
                       coalesce(sum(amount) filter (where reversed_on is not null), 0) as reversed
                from lms_accrual_gl where as_of = ?""", Date.valueOf(asOf));
    }
}
