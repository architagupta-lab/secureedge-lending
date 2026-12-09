package in.secureedge.lending.los.credit.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * A scorecard definition as the admin API takes and returns it (Blueprint 10.7). Each parameter maps its value to points through
 * bands; the weighted total maps to a grade and a decision. A change is always a NEW version: versions are never edited.
 *
 * @param productCode null = default for every product without its own scorecard
 */
public record ScorecardSpec(String code, String productCode, LocalDate effectiveFrom, String description, List<Param> params,
        List<Grade> grades) {

    /** @param paramCode one the scoring service supplies: see {@code ScorecardValidator.SUPPORTED_PARAMS} */
    public record Param(String paramCode, int weight, List<Band> bands) {
    }

    /**
     * Band [from, to): {@code to} null = no upper limit. {@code forMissing} = the band used when the value is absent; it has no
     * from / to.
     */
    public record Band(BigDecimal from, BigDecimal to, boolean forMissing, int points, String label) {
    }

    /** Grade applies when the total is at least {@code minScore}; {@code roiPremium} is added to the card rate (percent points). */
    public record Grade(String grade, BigDecimal minScore, String decision, BigDecimal roiPremium) {
    }
}
