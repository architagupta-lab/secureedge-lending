package in.secureedge.lending.los.credit.repository;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** SQL for the admin APIs on the scorecard tables (the scoring read path is ScorecardJdbcRepository). */
@Repository
@RequiredArgsConstructor
public class ScorecardAdminJdbcRepository {

    /** A scorecard version without its parameters. */
    public record Header(Long id, String code, int version, String productCode, LocalDate effectiveFrom, boolean active,
            String description, int paramCount) {
    }

    public record ParamRow(Long id, String paramCode, int weight) {
    }

    public record BandRow(BigDecimal from, BigDecimal to, boolean forMissing, int points, String label) {
    }

    public record GradeRow(String grade, BigDecimal minScore, String decision, BigDecimal roiPremium) {
    }

    private static final String HEADER = """
            select s.id, s.code, s.version, s.product_code, s.effective_from, s.active, s.description,
                   (select count(*) from cfg_scorecard_param p where p.scorecard_id = s.id)
            from cfg_scorecard s""";

    private final JdbcTemplate jdbc;

    private static Header header(java.sql.ResultSet rs, int i) throws java.sql.SQLException {
        return new Header(rs.getLong(1), rs.getString(2), rs.getInt(3), rs.getString(4), rs.getDate(5).toLocalDate(),
                rs.getBoolean(6), rs.getString(7), rs.getInt(8));
    }

    public List<Header> findAll() {
        return jdbc.query(HEADER + " order by s.code, s.version desc", ScorecardAdminJdbcRepository::header);
    }

    public Optional<Header> find(Long id) {
        return jdbc.query(HEADER + " where s.id = ?", ScorecardAdminJdbcRepository::header, id).stream().findFirst();
    }

    public List<ParamRow> findParams(Long scorecardId) {
        return jdbc.query("select id, param_code, weight from cfg_scorecard_param where scorecard_id = ? order by sort_order",
                (rs, i) -> new ParamRow(rs.getLong(1), rs.getString(2), rs.getInt(3)), scorecardId);
    }

    public List<BandRow> findBands(Long paramId) {
        return jdbc.query("""
                select from_value, to_value, for_missing, points, label from cfg_scorecard_band
                where param_id = ? order by for_missing desc, from_value""",
                (rs, i) -> new BandRow(rs.getBigDecimal(1), rs.getBigDecimal(2), rs.getBoolean(3), rs.getInt(4), rs.getString(5)), paramId);
    }

    public List<GradeRow> findGrades(Long scorecardId) {
        return jdbc.query("select grade, min_score, decision, roi_premium from cfg_scorecard_grade where scorecard_id = ? "
                + "order by min_score desc", (rs, i) -> new GradeRow(rs.getString(1), rs.getBigDecimal(2), rs.getString(3),
                        rs.getBigDecimal(4)), scorecardId);
    }

    /** Takes a lock per code so two approvals of the same code cannot pick the same version, then returns the highest version. */
    public int lockAndMaxVersion(String code) {
        jdbc.queryForList("select pg_advisory_xact_lock(hashtext(?))", "cfg_scorecard:" + code);
        Integer v = jdbc.queryForObject("select coalesce(max(version), 0) from cfg_scorecard where code = ?", Integer.class, code);
        return v == null ? 0 : v;
    }

    /** The latest start date among versions of this code in the same scope (product or default), if any. */
    public Optional<LocalDate> latestEffectiveFrom(String code, String productCode) {
        return jdbc.query("select max(effective_from) from cfg_scorecard where code = ? and product_code is not distinct from ?",
                (rs, i) -> rs.getDate(1) == null ? null : rs.getDate(1).toLocalDate(), code, productCode).stream()
                .filter(java.util.Objects::nonNull).findFirst();
    }

    /** Active default scorecards other than {@code excludeId} that already apply on {@code onDate}. */
    public int countOtherCurrentDefaults(Long excludeId, LocalDate onDate) {
        Integer n = jdbc.queryForObject("""
                select count(*) from cfg_scorecard where active and product_code is null and effective_from <= ? and id <> ?""",
                Integer.class, java.sql.Date.valueOf(onDate), excludeId);
        return n == null ? 0 : n;
    }

    public int countProduct(String productCode) {
        Integer n = jdbc.queryForObject("select count(*) from cfg_loan_product where code = ?", Integer.class, productCode);
        return n == null ? 0 : n;
    }

    public Long insertScorecard(String code, int version, String productCode, LocalDate effectiveFrom, String description) {
        return jdbc.queryForObject("""
                insert into cfg_scorecard (code, version, product_code, effective_from, active, description)
                values (?, ?, ?, ?, true, ?) returning id""", Long.class, code, version, productCode, java.sql.Date.valueOf(effectiveFrom),
                description);
    }

    public Long insertParam(Long scorecardId, String paramCode, int weight, int sortOrder) {
        return jdbc.queryForObject("insert into cfg_scorecard_param (scorecard_id, param_code, weight, sort_order) values (?, ?, ?, ?) "
                + "returning id", Long.class, scorecardId, paramCode, weight, sortOrder);
    }

    public void insertBand(Long paramId, BigDecimal from, BigDecimal to, boolean forMissing, int points, String label) {
        jdbc.update("insert into cfg_scorecard_band (param_id, from_value, to_value, for_missing, points, label) values (?, ?, ?, ?, ?, ?)",
                paramId, from, to, forMissing, points, label);
    }

    public void insertGrade(Long scorecardId, String grade, BigDecimal minScore, String decision, BigDecimal roiPremium) {
        jdbc.update("insert into cfg_scorecard_grade (scorecard_id, grade, min_score, decision, roi_premium) values (?, ?, ?, ?, ?)",
                scorecardId, grade, minScore, decision, roiPremium);
    }

    public int deactivate(Long id) {
        return jdbc.update("update cfg_scorecard set active = false where id = ?", id);
    }
}
