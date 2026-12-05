package in.secureedge.lending.los.credit.client;

import in.secureedge.lending.los.credit.model.ScorecardEngine;
import in.secureedge.lending.los.credit.model.ScorecardEngine.Band;
import in.secureedge.lending.los.credit.model.ScorecardEngine.Grade;
import in.secureedge.lending.los.credit.model.ScorecardEngine.Param;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Loads the scorecard that applies to a product on a date: the product's own active scorecard if one
 * exists, else the default (product_code null); highest version effective on that date.
 */
@Component
@RequiredArgsConstructor
public class ScorecardLoader {

    private final JdbcTemplate jdbc;

    public ScorecardEngine.Definition load(String productCode, LocalDate onDate) {
        List<Map<String, Object>> cards = jdbc.queryForList("""
                select id, code, version from cfg_scorecard
                where active and effective_from <= ? and (product_code = ? or product_code is null)
                order by (product_code is null), version desc limit 1""", onDate, productCode);
        if (cards.isEmpty()) {
            throw new IllegalStateException("No active scorecard for product " + productCode);
        }
        long id = ((Number) cards.get(0).get("id")).longValue();
        List<Param> params = jdbc.query(
                "select id, param_code, weight from cfg_scorecard_param where scorecard_id = ? order by sort_order",
                (rs, i) -> new Param(rs.getString("param_code"), rs.getInt("weight"), bands(rs.getLong("id"))), id);
        List<Grade> grades = jdbc.query(
                "select grade, min_score, decision, roi_premium from cfg_scorecard_grade where scorecard_id = ?",
                (rs, i) -> new Grade(rs.getString("grade"), rs.getBigDecimal("min_score"), rs.getString("decision"),
                        rs.getBigDecimal("roi_premium")), id);
        return new ScorecardEngine.Definition((String) cards.get(0).get("code"),
                ((Number) cards.get(0).get("version")).intValue(), params, grades);
    }

    private List<Band> bands(long paramId) {
        return jdbc.query("""
                select from_value, to_value, for_missing, points, label from cfg_scorecard_band
                where param_id = ? order by for_missing desc, from_value""",
                (rs, i) -> new Band(rs.getBigDecimal("from_value"), rs.getBigDecimal("to_value"),
                        rs.getBoolean("for_missing"), rs.getInt("points"), rs.getString("label")), paramId);
    }
}
