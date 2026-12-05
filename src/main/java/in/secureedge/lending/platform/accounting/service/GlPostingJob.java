package in.secureedge.lending.platform.accounting.service;

import in.secureedge.lending.platform.batch.api.EodJob;
import in.secureedge.lending.platform.integration.api.CbsPort;
import java.time.LocalDate;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * EOD #10 (Blueprint 13.1): aggregates unposted GL entries (value date <= business date) by GL code, branch and
 * side, sends one balanced batch to CBS, marks the entries posted. Idempotent: CBS de-duplicates on the batch
 * ref and only unposted rows are picked.
 */
@Component
@RequiredArgsConstructor
class GlPostingJob implements EodJob {

    private final JdbcTemplate jdbc;
    private final CbsPort cbs;

    @Override
    public int order() {
        return 100;
    }

    @Override
    public String name() {
        return "GlPostingJob";
    }

    @Override
    public List<Long> items(LocalDate businessDate) {
        Long n = jdbc.queryForObject("select count(*) from acc_gl_entry where not posted_to_cbs and value_date <= ?",
                Long.class, businessDate);
        return n == null || n == 0 ? List.of() : List.of(0L); // one batch per business date
    }

    @Override
    public void process(Long ignored, LocalDate businessDate) {
        List<CbsPort.GlLine> lines = jdbc.query("""
                select gl_code, branch_id, dr_cr, sum(amount) from acc_gl_entry
                where not posted_to_cbs and value_date <= ? group by gl_code, branch_id, dr_cr order by 1, 2, 3""",
                (rs, i) -> new CbsPort.GlLine(rs.getString(1), rs.getLong(2), rs.getString(3), rs.getBigDecimal(4)),
                businessDate);
        String batch = "GL-" + businessDate;
        String ref = cbs.postJournal(batch, businessDate, lines);
        jdbc.update("update acc_gl_entry set posted_to_cbs = true, cbs_ref = ? where not posted_to_cbs and value_date <= ?",
                ref, businessDate);
    }
}
