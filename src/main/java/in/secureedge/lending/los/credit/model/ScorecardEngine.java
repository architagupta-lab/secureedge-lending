package in.secureedge.lending.los.credit.model;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Scorecard (Blueprint 10.7): each parameter's value maps to points (0-100) through bands; the
 * weighted average is the total (0-100); the total maps to a grade and a decision.
 * Pure Java and fully explainable: the breakdown says which band each value fell into.
 */
public final class ScorecardEngine {

    /** Band [from, to) - {@code to} null = no upper limit. {@code forMissing} = band used when the value is absent. */
    public record Band(BigDecimal from, BigDecimal to, boolean forMissing, int points, String label) {
        boolean matches(BigDecimal v) {
            if (v == null) {
                return forMissing;
            }
            return !forMissing && v.compareTo(from) >= 0 && (to == null || v.compareTo(to) < 0);
        }
    }

    public record Param(String code, int weight, List<Band> bands) {
    }

    /** Grade applies when total >= minScore (grades checked from highest minScore down). */
    public record Grade(String grade, BigDecimal minScore, String decision, BigDecimal roiPremium) {
    }

    public record Definition(String code, int version, List<Param> params, List<Grade> grades) {
    }

    public record Line(String param, BigDecimal value, String band, int points, int weight, BigDecimal weighted) {
    }

    public record Result(String scorecardCode, int version, BigDecimal total, String grade, String decision,
            BigDecimal roiPremium, List<Line> breakdown) {
    }

    private ScorecardEngine() {
    }

    public static Result evaluate(Definition def, Map<String, BigDecimal> values) {
        int totalWeight = def.params().stream().mapToInt(Param::weight).sum();
        if (totalWeight <= 0) {
            throw new IllegalStateException("Scorecard " + def.code() + " has no weights");
        }
        List<Line> lines = new ArrayList<>();
        BigDecimal sum = BigDecimal.ZERO;
        for (Param p : def.params()) {
            BigDecimal v = values.get(p.code());
            Band band = p.bands().stream().filter(b -> b.matches(v)).findFirst()
                    .orElseThrow(() -> new IllegalStateException("No band of " + p.code() + " covers value " + v));
            BigDecimal weighted = BigDecimal.valueOf((long) band.points() * p.weight())
                    .divide(BigDecimal.valueOf(totalWeight), 2, RoundingMode.HALF_UP);
            sum = sum.add(BigDecimal.valueOf((long) band.points() * p.weight()));
            lines.add(new Line(p.code(), v, band.label(), band.points(), p.weight(), weighted));
        }
        BigDecimal total = sum.divide(BigDecimal.valueOf(totalWeight), 2, RoundingMode.HALF_UP);
        Grade g = def.grades().stream()
                .sorted((a, b) -> b.minScore().compareTo(a.minScore()))
                .filter(x -> total.compareTo(x.minScore()) >= 0)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("No grade for total " + total));
        return new Result(def.code(), def.version(), total, g.grade(), g.decision(), g.roiPremium(), lines);
    }
}
