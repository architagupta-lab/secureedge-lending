package in.secureedge.lending.los.credit.repository;

import in.secureedge.lending.los.credit.model.ScorecardEngine;
import in.secureedge.lending.los.credit.model.ScorecardEngine.Band;
import in.secureedge.lending.los.credit.model.ScorecardEngine.Grade;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/**
 * SQL moved unchanged out of ScorecardLoader: same statements, same parameters, same results.
 */
@Repository
@RequiredArgsConstructor
public class ScorecardJdbcRepository {

    private final JdbcTemplate jdbc;

    public List<Map<String, Object>> findActiveScorecards(LocalDate onDate, String productCode) {
        return jdbc.queryForList("""
                select id, code, version from cfg_scorecard
                where active and effective_from <= ? and (product_code = ? or product_code is null)
                order by (product_code is null), version desc limit 1""", onDate, productCode);
    }

    public <T> List<T> findScorecardParamByScorecardId(RowMapper<T> rowMapper, long id) {
        return jdbc.query("select id, param_code, weight from cfg_scorecard_param where scorecard_id = ? order by sort_order", rowMapper, id);
    }

    public List<ScorecardEngine.Grade> findScorecardGradeByScorecardId(long id) {
        return jdbc.query("select grade, min_score, decision, roi_premium from cfg_scorecard_grade where scorecard_id = ?",
                (rs, i) -> new Grade(rs.getString("grade"), rs.getBigDecimal("min_score"), rs.getString("decision"),
                        rs.getBigDecimal("roi_premium")), id);
    }

    public List<ScorecardEngine.Band> findScorecardBandByParamId(long paramId) {
        return jdbc.query("""
                select from_value, to_value, for_missing, points, label from cfg_scorecard_band
                where param_id = ? order by for_missing desc, from_value""", (rs, i) -> new Band(rs.getBigDecimal("from_value"), rs.getBigDecimal("to_value"),
                        rs.getBoolean("for_missing"), rs.getInt("points"), rs.getString("label")), paramId);
    }
}
