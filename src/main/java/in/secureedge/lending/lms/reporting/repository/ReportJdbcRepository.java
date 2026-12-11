package in.secureedge.lending.lms.reporting.repository;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * SQL moved unchanged out of BureauReportingFileJob, CustomerDocumentService, ReportService, ReportSnapshotJob: same statements, same parameters, same results.
 */
@Repository
@RequiredArgsConstructor
public class ReportJdbcRepository {

    private final JdbcTemplate jdbc;

    public Long insertCicFileRequest(String params) {
        return jdbc.queryForObject("""
                insert into rpt_report_request (report_code, params, status, requested_by, requested_at)
                values ('CIC_FILE', ?::jsonb, 'QUEUED', 0, now()) returning id""", Long.class, params);
    }

    public List<Map<String, Object>> findStatementLines(Long loanId, LocalDate valueDateFrom, LocalDate valueDateTo) {
        return jdbc.queryForList("""
                        select value_date, txn_type, component, dr_cr, amount, ref_no from lms_ledger_entry
                        where loan_account_id = ? and value_date between ? and ? order by value_date, id""", loanId, valueDateFrom, valueDateTo);
    }

    public Map<String, Object> sumRepaidPrincipalAndInterest(Long loanId, LocalDate valueDateFrom, LocalDate valueDateTo) {
        return jdbc.queryForMap("""
                        select coalesce(sum(amount) filter (where component = 'PRINCIPAL'), 0) as principal,
                               coalesce(sum(amount) filter (where component = 'INTEREST'), 0) as interest
                        from lms_ledger_entry where loan_account_id = ? and dr_cr = 'CR' and txn_type in ('RECEIPT','PREPAYMENT')
                        and value_date between ? and ?""", loanId, valueDateFrom, valueDateTo);
    }

    /** Loans with an interest receipt in the period (year-end certificates, N6). */
    public java.util.List<Long> findLoanIdsWithInterestPaid(LocalDate valueDateFrom, LocalDate valueDateTo) {
        return jdbc.queryForList("""
                select distinct loan_account_id from lms_ledger_entry
                where dr_cr = 'CR' and component = 'INTEREST' and amount > 0 and txn_type in ('RECEIPT','PREPAYMENT')
                and value_date between ? and ? order by loan_account_id""", Long.class, valueDateFrom, valueDateTo);
    }

    public Map<String, Object> sumReversedPrincipalAndInterest(Long loanId, LocalDate valueDateFrom, LocalDate valueDateTo) {
        return jdbc.queryForMap("""
                        select coalesce(sum(amount) filter (where component = 'PRINCIPAL'), 0) as principal,
                               coalesce(sum(amount) filter (where component = 'INTEREST'), 0) as interest
                        from lms_ledger_entry where loan_account_id = ? and txn_type = 'REVERSAL' and value_date between ? and ?""", loanId, valueDateFrom,
                                valueDateTo);
    }

    public Long insertReportRequest(String code, String params, Long userId) {
        return jdbc.queryForObject("""
                insert into rpt_report_request (report_code, params, status, requested_by, requested_at)
                values (?, ?::jsonb, 'QUEUED', ?, now()) returning id""", Long.class, code, params, userId);
    }

    public Map<String, Object> getReportRequestById(Long requestId) {
        return jdbc.queryForMap("select * from rpt_report_request where id = ?", requestId);
    }

    public int markReportRequestRunning(Long requestId) {
        return jdbc.update("update rpt_report_request set status = 'RUNNING' where id = ?", requestId);
    }

    public int markReportRequestReady(Long id, int rowCount, String summary, Long requestId) {
        return jdbc.update("update rpt_report_request set status = 'READY', document_id = ?, row_count = ?, summary = ?::jsonb, "
                    + "finished_at = now() where id = ?", id, rowCount, summary, requestId);
    }

    public int markReportRequestFailed(String error, Long requestId) {
        return jdbc.update("update rpt_report_request set status = 'FAILED', error = ?, finished_at = now() where id = ?", error, requestId);
    }

    public List<Map<String, Object>> findReportRequestsByUser(Long userId) {
        return jdbc.queryForList("""
                select id, report_code, params::text as params, status, row_count, summary::text as summary, requested_at, finished_at,
                       error, requested_by = 0 as system_generated
                from rpt_report_request where requested_by = ? or requested_by = 0 order by id desc limit 100""", userId);
    }

    public List<Map<String, Object>> findReportRequestById(Long requestId) {
        return jdbc.queryForList("select * from rpt_report_request where id = ?", requestId);
    }

    public int deleteLoanSnapshots(LocalDate businessDate) {
        return jdbc.update("delete from rpt_loan_snapshot where business_date = ?", businessDate);
    }

    public int insertLoanSnapshot(LocalDate d, LocalDate dueDate) {
        return jdbc.update("""
                insert into rpt_loan_snapshot (business_date, loan_account_id, loan_no, branch_id, product_code, status,
                  asset_class, npa_date, dpd, bucket, principal_outstanding, interest_due, charges_due, overdue, provision)
                select ?, l.id, l.loan_no, l.branch_id, l.product_code, l.status, l.asset_class, l.npa_date, l.dpd,
                       coalesce((select b.bucket from cfg_dpd_bucket b where l.dpd between b.from_dpd and b.to_dpd), 'CURRENT'),
                       coalesce(sum(case when e.component = 'PRINCIPAL' then (case when e.dr_cr = 'DR' then e.amount else -e.amount end) end), 0),
                       coalesce(sum(case when e.component = 'INTEREST' then (case when e.dr_cr = 'DR' then e.amount else -e.amount end) end), 0),
                       coalesce(sum(case when e.component = 'CHARGE' then (case when e.dr_cr = 'DR' then e.amount else -e.amount end) end), 0),
                       coalesce((select sum(i.principal_due - i.principal_paid + i.interest_due - i.interest_paid)
                                 from lms_installment_due i where i.loan_account_id = l.id and i.due_date < ?), 0),
                       coalesce((select p.provision from lms_provision p where p.loan_account_id = l.id order by p.as_of_date desc limit 1), 0)
                from lms_loan_account l left join lms_ledger_entry e on e.loan_account_id = l.id
                where l.status not in ('CREATED','CANCELLED')
                group by l.id""", d, dueDate);
    }
}
