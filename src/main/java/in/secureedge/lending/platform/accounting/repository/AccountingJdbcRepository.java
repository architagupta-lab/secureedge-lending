package in.secureedge.lending.platform.accounting.repository;

import in.secureedge.lending.platform.integration.api.CbsPort;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * SQL moved unchanged out of AccountingService, GlPostingJob: same statements, same parameters, same results.
 */
@Repository
@RequiredArgsConstructor
public class AccountingJdbcRepository {

    private final JdbcTemplate jdbc;

    public List<Map.Entry<String,String>> findActiveGlCodes() {
        return jdbc.query("select logical_account, gl_code from acc_gl_code where active", (rs, i) -> Map.entry(rs.getString(1), rs.getString(2)));
    }

    public int insertGlEntry(String txnRef, String gl, String account, Long branchId, String drCr, BigDecimal amount, LocalDate valueDate) {
        return jdbc.update("""
                    insert into acc_gl_entry (txn_ref, gl_code, logical_account, branch_id, dr_cr, amount, value_date)
                    values (?, ?, ?, ?, ?, ?, ?)""", txnRef, gl, account, branchId, drCr, amount, valueDate);
    }

    public Long countUnpostedGlEntries(LocalDate businessDate) {
        return jdbc.queryForObject("select count(*) from acc_gl_entry where not posted_to_cbs and value_date <= ?", Long.class, businessDate);
    }

    public List<CbsPort.GlLine> findUnpostedGlTotals(LocalDate businessDate) {
        return jdbc.query("""
                select gl_code, branch_id, dr_cr, sum(amount) from acc_gl_entry
                where not posted_to_cbs and value_date <= ? group by gl_code, branch_id, dr_cr order by 1, 2, 3""",
                        (rs, i) -> new CbsPort.GlLine(rs.getString(1), rs.getLong(2), rs.getString(3), rs.getBigDecimal(4)), businessDate);
    }

    public int markGlEntriesPosted(String ref, LocalDate businessDate) {
        return jdbc.update("update acc_gl_entry set posted_to_cbs = true, cbs_ref = ? where not posted_to_cbs and value_date <= ?", ref, businessDate);
    }
}
