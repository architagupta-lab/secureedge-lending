package in.secureedge.lending.lms.loanaccount.repository;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * SQL moved unchanged out of LoanAccountService, LoanQueryService: same statements, same parameters, same results.
 */
@Repository
@RequiredArgsConstructor
public class LoanAccountJdbcRepository {

    private final JdbcTemplate jdbc;

    public Long nextLoanNumber() {
        return jdbc.queryForObject("select nextval('lms_loan_seq')", Long.class);
    }

    public BigDecimal sumAccruedInterestSince(Long loanId, LocalDate accrualDate) {
        return jdbc.queryForObject("""
                select coalesce(sum(amount), 0) from lms_interest_accrual where loan_account_id = ? and accrual_date > ?""", BigDecimal.class, loanId,
                        accrualDate);
    }

    public int upsertInterestAccrual(Long loanId, LocalDate accrualDate, BigDecimal principal, BigDecimal roi, BigDecimal amount, BigDecimal amount2,
            Long loanId2, LocalDate lastDue, LocalDate date) {
        return jdbc.update("""
                insert into lms_interest_accrual (loan_account_id, accrual_date, opening_principal, rate, amount, cumulative)
                values (?, ?, ?, ?, ?, ? + (select coalesce(sum(amount), 0) from lms_interest_accrual
                                            where loan_account_id = ? and accrual_date > ? and accrual_date < ?))
                on conflict (loan_account_id, accrual_date) do nothing""", loanId, accrualDate, principal, roi, amount, amount2, loanId2, lastDue, date);
    }

    public String findDpdBucketFor(int dpdF) {
        return jdbc.query("select bucket from cfg_dpd_bucket where ? between from_dpd and to_dpd", rs -> rs.next() ? rs.getString(1) : "UNKNOWN", dpdF);
    }

    public int upsertDpdHistory(Long loanId, LocalDate businessDate, int dpd, String bucket, BigDecimal overdue) {
        return jdbc.update("""
                insert into lms_dpd_history (loan_account_id, business_date, dpd, bucket, overdue_amount) values (?, ?, ?, ?, ?)
                on conflict (loan_account_id, business_date) do update set dpd = excluded.dpd, bucket = excluded.bucket,
                  overdue_amount = excluded.overdue_amount""", loanId, businessDate, dpd, bucket, overdue);
    }

    public Object[] findNextInstallment(Long loanId, int version, LocalDate asOf) {
        return jdbc.query("""
                select installment_no, due_date, emi from lms_repayment_schedule where loan_account_id = ? and schedule_version = ?
                and due_date > ? order by installment_no limit 1""", rs -> rs.next()
                ? new Object[] {rs.getInt(1), rs.getDate(2).toLocalDate(), rs.getBigDecimal(3)} : null, loanId, version, asOf);
    }

    public LocalDate getFirstDisbursalDate(Long loanId) {
        return jdbc.queryForObject("select min(value_date) from lms_ledger_entry where loan_account_id = ? and txn_type = 'DISBURSAL'", LocalDate.class,
                loanId);
    }

    public int upsertAssetClassification(Long loanId, LocalDate businessDate, String assetClass, LocalDate npaDate, int dpd) {
        return jdbc.update("""
                insert into lms_asset_classification (loan_account_id, business_date, asset_class, npa_date, dpd)
                values (?, ?, ?, ?, ?) on conflict (loan_account_id, business_date) do update
                set asset_class = excluded.asset_class, npa_date = excluded.npa_date, dpd = excluded.dpd""", loanId, businessDate, assetClass, npaDate, dpd);
    }

    public List<Map<String, Object>> findDisbursals(Long id) {
        return jdbc.queryForList("""
                select id, tranche_no, amount, mode, status, utr, value_date, failure_reason from lms_disbursal
                where loan_account_id = ? order by id""", id);
    }

    public List<Map<String, Object>> findDpdHistory(Long id) {
        return jdbc.queryForList("""
                select business_date, dpd, bucket, overdue_amount from lms_dpd_history where loan_account_id = ?
                order by business_date desc limit 30""", id);
    }

    public List<Map<String, Object>> findSchedule(String value, Long id, Integer scheduleVersion) {
        return jdbc.queryForList("""
                select s.installment_no, s.due_date, s.opening_principal, s.interest, s.principal, s.emi, s.closing_principal,
                       d.principal_paid, d.interest_paid, d.fully_paid_date,
                       case when d.id is null and ? = 'CLOSED' then 'CLOSED'
                            when d.id is null then 'SCHEDULED' when d.fully_paid_date is not null then 'PAID'
                            when d.principal_paid + d.interest_paid > 0 then 'PARTIAL' else 'DUE' end as status
                from lms_repayment_schedule s
                left join lms_installment_due d on d.loan_account_id = s.loan_account_id and d.installment_no = s.installment_no
                where s.loan_account_id = ? and s.schedule_version = ? order by s.installment_no""", value, id, scheduleVersion);
    }

    public List<Map<String, Object>> findLedger(Long id, LocalDate valueDateFrom, LocalDate valueDateTo) {
        return jdbc.queryForList("""
                select id, txn_no, txn_type, component, dr_cr, amount, value_date, posting_date, ref_no, installment_no
                from lms_ledger_entry where loan_account_id = ? and value_date between ? and ? order by id""", id, valueDateFrom, valueDateTo);
    }
}
