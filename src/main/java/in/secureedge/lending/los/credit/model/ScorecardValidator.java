package in.secureedge.lending.los.credit.model;

import in.secureedge.lending.los.credit.dto.ScorecardSpec;
import in.secureedge.lending.los.credit.dto.ScorecardSpec.Band;
import in.secureedge.lending.los.credit.dto.ScorecardSpec.Grade;
import in.secureedge.lending.los.credit.dto.ScorecardSpec.Param;
import in.secureedge.lending.platform.common.exception.BusinessException;
import java.math.BigDecimal;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Checks a scorecard definition so that scoring can never fail at run time ({@link ScorecardEngine} throws when no band covers a
 * value or no grade matches a total). Pure Java: no database, no clock.
 */
public final class ScorecardValidator {

    /** The values CreditService supplies for scoring. A parameter outside this set would always be missing. */
    public static final Set<String> SUPPORTED_PARAMS = Set.of("BUREAU_SCORE", "AGE", "FOIR_PCT", "MAX_DPD_12M", "ENQUIRIES_6M");

    /** Parameters whose value can be absent (no bureau history), so they need a band for missing. */
    private static final Set<String> NULLABLE_PARAMS = Set.of("BUREAU_SCORE");
    private static final Set<String> DECISIONS = Set.of("NORMAL", "RISK_PREMIUM", "AUTO_REJECT");
    private static final Pattern CODE = Pattern.compile("^[A-Z][A-Z0-9_]{2,29}$");
    private static final Pattern GRADE = Pattern.compile("^[A-Z]{1,2}$");
    private static final BigDecimal HUNDRED = new BigDecimal("100");
    private static final BigDecimal MAX_BAND_VALUE = new BigDecimal("99999999");
    private static final BigDecimal MAX_PREMIUM = new BigDecimal("99.999999");
    private static final int MAX_PARAMS = 10;
    private static final int MAX_BANDS = 30;
    private static final int MAX_GRADES = 10;
    private static final int MAX_LABEL = 40;
    private static final int MAX_DESCRIPTION = 200;

    private ScorecardValidator() {
    }

    /** Throws SCD-1xx (422) with the first problem found. */
    public static void validate(ScorecardSpec s) {
        if (s == null || s.code() == null || !CODE.matcher(s.code()).matches()) {
            throw fail("SCD-101", "code must be 3 to 30 characters: capital letters, digits and underscore");
        }
        if (s.effectiveFrom() == null) {
            throw fail("SCD-101", "effectiveFrom is required");
        }
        if (s.description() != null && s.description().length() > MAX_DESCRIPTION) {
            throw fail("SCD-101", "description is at most " + MAX_DESCRIPTION + " characters");
        }
        validateParams(s.params());
        validateGrades(s.grades());
    }

    private static void validateParams(List<Param> params) {
        if (params == null || params.isEmpty() || params.size() > MAX_PARAMS) {
            throw fail("SCD-102", "A scorecard needs 1 to " + MAX_PARAMS + " parameters");
        }
        Set<String> seen = new HashSet<>();
        int totalWeight = 0;
        for (Param p : params) {
            if (p == null || p.paramCode() == null || !SUPPORTED_PARAMS.contains(p.paramCode())) {
                throw fail("SCD-102", "paramCode must be one of " + SUPPORTED_PARAMS.stream().sorted().toList());
            }
            if (!seen.add(p.paramCode())) {
                throw fail("SCD-102", "Parameter " + p.paramCode() + " is listed twice");
            }
            if (p.weight() < 1 || p.weight() > 100) {
                throw fail("SCD-103", "The weight of " + p.paramCode() + " must be between 1 and 100");
            }
            totalWeight += p.weight();
            validateBands(p);
        }
        if (totalWeight != 100) {
            throw fail("SCD-103", "Weights must add up to 100 (they add up to " + totalWeight + ")");
        }
    }

    private static void validateBands(Param p) {
        List<Band> bands = p.bands();
        if (bands == null || bands.isEmpty() || bands.size() > MAX_BANDS) {
            throw fail("SCD-104", p.paramCode() + " needs 1 to " + MAX_BANDS + " bands");
        }
        long missing = bands.stream().filter(b -> b != null && b.forMissing()).count();
        if (missing > 1 || (missing == 0 && NULLABLE_PARAMS.contains(p.paramCode()))) {
            throw fail("SCD-104", p.paramCode() + " needs exactly one band for a missing value"
                    + (NULLABLE_PARAMS.contains(p.paramCode()) ? "" : " (at most one)"));
        }
        for (Band b : bands) {
            if (b == null || b.points() < 0 || b.points() > 100) {
                throw fail("SCD-104", "Band points of " + p.paramCode() + " must be between 0 and 100");
            }
            if (b.label() == null || b.label().isBlank() || b.label().length() > MAX_LABEL) {
                throw fail("SCD-104", "Every band of " + p.paramCode() + " needs a label of up to " + MAX_LABEL + " characters");
            }
            if (b.forMissing() && (b.from() != null || b.to() != null)) {
                throw fail("SCD-104", "The band for a missing value of " + p.paramCode() + " has no from / to");
            }
        }
        List<Band> ranges = bands.stream().filter(b -> !b.forMissing()).sorted(Comparator.comparing(Band::from, Comparator.nullsFirst(
                Comparator.naturalOrder()))).toList();
        if (ranges.isEmpty()) {
            throw fail("SCD-105", p.paramCode() + " needs at least one value band");
        }
        for (int i = 0; i < ranges.size(); i++) {
            Band b = ranges.get(i);
            boolean last = i == ranges.size() - 1;
            if (b.from() == null || badNumber(b.from(), 4, MAX_BAND_VALUE) || (b.to() != null && badNumber(b.to(), 4, MAX_BAND_VALUE))) {
                throw fail("SCD-105", "Band limits of " + p.paramCode() + " must be numbers with at most 4 decimals");
            }
            if (b.to() == null && !last) {
                throw fail("SCD-105", "Only the highest band of " + p.paramCode() + " can have no upper limit");
            }
            if (b.to() != null && b.to().compareTo(b.from()) <= 0) {
                throw fail("SCD-105", "In " + p.paramCode() + " a band's 'to' must be above its 'from' (" + b.label() + ")");
            }
            if (last && b.to() != null) {
                throw fail("SCD-105", "The highest band of " + p.paramCode() + " must have no upper limit, or high values would not score");
            }
            if (!last && b.to().compareTo(ranges.get(i + 1).from()) != 0) {
                throw fail("SCD-105", "Bands of " + p.paramCode() + " must follow each other without a gap or overlap (" + b.label() + ")");
            }
        }
    }

    private static void validateGrades(List<Grade> grades) {
        if (grades == null || grades.isEmpty() || grades.size() > MAX_GRADES) {
            throw fail("SCD-106", "A scorecard needs 1 to " + MAX_GRADES + " grades");
        }
        Set<String> codes = new HashSet<>();
        Set<BigDecimal> minimums = new HashSet<>();
        boolean zero = false;
        for (Grade g : grades) {
            if (g == null || g.grade() == null || !GRADE.matcher(g.grade()).matches() || !codes.add(g.grade())) {
                throw fail("SCD-106", "Each grade is 1 or 2 capital letters and used once");
            }
            if (g.decision() == null || !DECISIONS.contains(g.decision())) {
                throw fail("SCD-106", "decision of grade " + g.grade() + " must be one of " + DECISIONS.stream().sorted().toList());
            }
            if (g.minScore() == null || g.minScore().signum() < 0 || g.minScore().compareTo(HUNDRED) > 0 || badNumber(g.minScore(), 2,
                    HUNDRED) || !minimums.add(g.minScore().stripTrailingZeros())) {
                throw fail("SCD-106", "minScore of grade " + g.grade() + " must be 0 to 100 with at most 2 decimals, and different per grade");
            }
            if (g.roiPremium() == null || g.roiPremium().signum() < 0 || badNumber(g.roiPremium(), 6, MAX_PREMIUM)) {
                throw fail("SCD-106", "roiPremium of grade " + g.grade() + " must be 0 or more with at most 6 decimals");
            }
            zero |= g.minScore().signum() == 0;
        }
        if (!zero) {
            throw fail("SCD-106", "One grade must start at minScore 0, or low totals would have no grade");
        }
    }

    private static boolean badNumber(BigDecimal v, int scale, BigDecimal max) {
        return v.stripTrailingZeros().scale() > scale || v.abs().compareTo(max) > 0;
    }

    private static BusinessException fail(String code, String message) {
        return new BusinessException(code, message);
    }
}
