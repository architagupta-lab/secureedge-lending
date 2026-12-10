package in.secureedge.lending.lms.reporting.repository;

import java.sql.Date;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** SQL for the regulatory returns (cfg_regulatory_return, rpt_regulatory_return_run). */
@Repository
@RequiredArgsConstructor
public class RegulatoryReturnJdbcRepository {

    public record Return(Long id, String code, String title, String reportCode, String paramStyle, boolean active) {
    }

    /** A generated return with the state of the report request behind it. */
    public record Run(Long id, Long returnId, LocalDate asOf, Long requestId, String status) {
    }

    private final JdbcTemplate jdbc;

    private static Return ret(java.sql.ResultSet rs, int i) throws java.sql.SQLException {
        return new Return(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5), rs.getBoolean(6));
    }

    private static final String RETURN = "select id, code, title, report_code, param_style, active from cfg_regulatory_return";

    public List<Long> findActiveIds() {
        return jdbc.queryForList("select id from cfg_regulatory_return where active order by id", Long.class);
    }

    public List<Return> findAll() {
        return jdbc.query(RETURN + " order by id", RegulatoryReturnJdbcRepository::ret);
    }

    public Optional<Return> findById(Long id) {
        return jdbc.query(RETURN + " where id = ?", RegulatoryReturnJdbcRepository::ret, id).stream().findFirst();
    }

    public Optional<Return> findByCode(String code) {
        return jdbc.query(RETURN + " where code = ?", RegulatoryReturnJdbcRepository::ret, code).stream().findFirst();
    }

    public Optional<Run> findRun(Long returnId, LocalDate asOf) {
        return jdbc.query("""
                select r.id, r.return_id, r.as_of, r.request_id, q.status from rpt_regulatory_return_run r
                join rpt_report_request q on q.id = r.request_id where r.return_id = ? and r.as_of = ?""",
                (rs, i) -> new Run(rs.getLong(1), rs.getLong(2), rs.getDate(3).toLocalDate(), rs.getLong(4), rs.getString(5)),
                returnId, Date.valueOf(asOf)).stream().findFirst();
    }

    /** A system request (requested_by 0), run at once by the month-end job; anyone holding the report's permission may download it. */
    public Long insertRequest(String reportCode, String params) {
        return jdbc.queryForObject("""
                insert into rpt_report_request (report_code, params, status, requested_by, requested_at)
                values (?, ?::jsonb, 'QUEUED', 0, now()) returning id""", Long.class, reportCode, params);
    }

    public void insertRun(Long returnId, LocalDate asOf, Long requestId) {
        jdbc.update("insert into rpt_regulatory_return_run (return_id, as_of, request_id) values (?, ?, ?)", returnId,
                Date.valueOf(asOf), requestId);
    }

    public void updateRunRequest(Long runId, Long requestId) {
        jdbc.update("update rpt_regulatory_return_run set request_id = ?, created_at = now() where id = ?", requestId, runId);
    }

    public List<Map<String, Object>> findRuns(Long returnId, int limit) {
        return jdbc.queryForList("""
                select r.id as run_id, r.as_of, r.request_id, q.status, q.row_count, q.document_id, q.error, r.created_at
                from rpt_regulatory_return_run r join rpt_report_request q on q.id = r.request_id
                where r.return_id = ? order by r.as_of desc limit ?""", returnId, limit);
    }

    public boolean anyLoans() {
        return Boolean.TRUE.equals(jdbc.queryForObject("select exists (select 1 from lms_loan_account)", Boolean.class));
    }

    public boolean snapshotOnOrBefore(LocalDate asOf) {
        return Boolean.TRUE.equals(jdbc.queryForObject("select exists (select 1 from rpt_loan_snapshot where business_date <= ?)",
                Boolean.class, Date.valueOf(asOf)));
    }
}
