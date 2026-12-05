package in.secureedge.lending.los.credit.client;

import in.secureedge.lending.los.credit.repository.ScorecardJdbcRepository;
import in.secureedge.lending.los.credit.model.ScorecardEngine;
import in.secureedge.lending.los.credit.model.ScorecardEngine.Band;
import in.secureedge.lending.los.credit.model.ScorecardEngine.Grade;
import in.secureedge.lending.los.credit.model.ScorecardEngine.Param;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Loads the scorecard that applies to a product on a date: the product's own active scorecard if one
 * exists, else the default (product_code null); highest version effective on that date.
 */
@Component
@RequiredArgsConstructor
public class ScorecardLoader {

    private final ScorecardJdbcRepository scorecardJdbcRepository;

    public ScorecardEngine.Definition load(String productCode, LocalDate onDate) {
        List<Map<String, Object>> cards = scorecardJdbcRepository.findActiveScorecards(onDate, productCode);
        if (cards.isEmpty()) {
            throw new IllegalStateException("No active scorecard for product " + productCode);
        }
        long id = ((Number) cards.get(0).get("id")).longValue();
        List<Param> params = scorecardJdbcRepository.findScorecardParamByScorecardId((rs, i) -> new Param(rs.getString("param_code"), rs.getInt("weight"),
                bands(rs.getLong("id"))),
                id);
        List<Grade> grades = scorecardJdbcRepository.findScorecardGradeByScorecardId(id);
        return new ScorecardEngine.Definition((String) cards.get(0).get("code"),
                ((Number) cards.get(0).get("version")).intValue(), params, grades);
    }

    private List<Band> bands(long paramId) {
        return scorecardJdbcRepository.findScorecardBandByParamId(paramId);
    }
}
