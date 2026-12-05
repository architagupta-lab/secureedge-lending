package in.secureedge.lending.lms.reporting.service;

import in.secureedge.lending.platform.batch.api.EodJob;
import java.time.LocalDate;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * EOD #12 (Blueprint 13.1): daily MIS snapshot of every loan (status, class, DPD, bucket, balances, provision) in one
 * set-based statement; reports read it instead of the OLTP tables. Idempotent per business date.
 */
@Component
@RequiredArgsConstructor
class ReportSnapshotJob implements EodJob {

    private final JdbcTemplate jdbc;

    @Override
    public int order() {
        return 110;
    }

    @Override
    public String name() {
        return "ReportSnapshotJob";
    }

    @Override
    public List<Long> items(LocalDate d) {
        return List.of(0L);
    }

    @Override
    public void process(Long ignored, LocalDate d) {
        jdbc.update("delete from rpt_loan_snapshot where business_date = ?", d);
        jdbc.update("""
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
                group by l.id""", d, d);
    }
}
