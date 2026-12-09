package in.secureedge.lending.los.credit;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import in.secureedge.lending.los.credit.dto.ScorecardSpec;
import in.secureedge.lending.los.credit.dto.ScorecardSpec.Band;
import in.secureedge.lending.los.credit.dto.ScorecardSpec.Grade;
import in.secureedge.lending.los.credit.dto.ScorecardSpec.Param;
import in.secureedge.lending.los.credit.model.ScorecardValidator;
import in.secureedge.lending.platform.common.exception.BusinessException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.Test;

class ScorecardValidatorTest {

    private static BigDecimal n(String v) {
        return new BigDecimal(v);
    }

    private static Band band(String from, String to, int points) {
        return new Band(n(from), to == null ? null : n(to), false, points, "b" + from);
    }

    private static ScorecardSpec valid() {
        Param bureau = new Param("BUREAU_SCORE", 60, List.of(new Band(null, null, true, 40, "No history"), band("0", "700", 30),
                band("700", null, 100)));
        Param age = new Param("AGE", 40, List.of(band("18", "30", 50), band("30", null, 90)));
        List<Grade> grades = List.of(new Grade("A", n("70"), "NORMAL", n("0")), new Grade("B", n("0"), "AUTO_REJECT", n("0")));
        return new ScorecardSpec("STD_RETAIL", null, LocalDate.of(2027, 1, 1), "d", List.of(bureau, age), grades);
    }

    private static ScorecardSpec with(UnaryOperator<ScorecardSpec> f) {
        return f.apply(valid());
    }

    private static void rejects(ScorecardSpec s, String code) {
        assertThatThrownBy(() -> ScorecardValidator.validate(s)).isInstanceOf(BusinessException.class).hasMessageContaining("");
        try {
            ScorecardValidator.validate(s);
        } catch (BusinessException e) {
            org.assertj.core.api.Assertions.assertThat(e.getCode()).isEqualTo(code);
        }
    }

    @Test
    void validCardPasses() {
        assertThatCode(() -> ScorecardValidator.validate(valid())).doesNotThrowAnyException();
    }

    @Test
    void badCodeAndUnknownParam() {
        rejects(with(s -> new ScorecardSpec("x", null, s.effectiveFrom(), null, s.params(), s.grades())), "SCD-101");
        rejects(with(s -> new ScorecardSpec(s.code(), null, s.effectiveFrom(), null,
                List.of(new Param("SHOE_SIZE", 100, List.of(band("0", null, 1)))), s.grades())), "SCD-102");
    }

    @Test
    void weightsMustAddTo100() {
        rejects(with(s -> new ScorecardSpec(s.code(), null, s.effectiveFrom(), null,
                List.of(s.params().get(0), new Param("AGE", 30, s.params().get(1).bands())), s.grades())), "SCD-103");
    }

    @Test
    void bureauNeedsMissingBand() {
        Param noMissing = new Param("BUREAU_SCORE", 60, List.of(band("0", null, 10)));
        rejects(with(s -> new ScorecardSpec(s.code(), null, s.effectiveFrom(), null, List.of(noMissing, s.params().get(1)), s.grades())),
                "SCD-104");
    }

    @Test
    void bandsMustBeContiguousAndOpenEnded() {
        Param gap = new Param("AGE", 40, List.of(band("18", "30", 50), band("31", null, 90)));
        rejects(with(s -> new ScorecardSpec(s.code(), null, s.effectiveFrom(), null, List.of(s.params().get(0), gap), s.grades())),
                "SCD-105");
        Param closed = new Param("AGE", 40, List.of(band("18", "30", 50), band("30", "60", 90)));
        rejects(with(s -> new ScorecardSpec(s.code(), null, s.effectiveFrom(), null, List.of(s.params().get(0), closed), s.grades())),
                "SCD-105");
    }

    @Test
    void gradesNeedZeroFloorAndKnownDecision() {
        rejects(with(s -> new ScorecardSpec(s.code(), null, s.effectiveFrom(), null, s.params(),
                List.of(new Grade("A", n("70"), "NORMAL", n("0"))))), "SCD-106");
        rejects(with(s -> new ScorecardSpec(s.code(), null, s.effectiveFrom(), null, s.params(),
                List.of(new Grade("A", n("0"), "MAYBE", n("0"))))), "SCD-106");
    }
}
