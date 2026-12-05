package in.secureedge.lending.los.credit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import in.secureedge.lending.los.credit.model.ScorecardEngine;
import in.secureedge.lending.los.credit.model.ScorecardEngine.Band;
import in.secureedge.lending.los.credit.model.ScorecardEngine.Definition;
import in.secureedge.lending.los.credit.model.ScorecardEngine.Grade;
import in.secureedge.lending.los.credit.model.ScorecardEngine.Param;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Same definition as the seeded STD_RETAIL v1 scorecard (V202612041000 migration). */
class ScorecardEngineTest {

    static BigDecimal d(String s) {
        return s == null ? null : new BigDecimal(s);
    }

    static Band b(String from, String to, int pts) {
        return new Band(d(from), d(to), false, pts, from + "-" + (to == null ? "" : to));
    }

    static final Definition STD = new Definition("STD_RETAIL", 1, List.of(
            new Param("BUREAU_SCORE", 40, List.of(new Band(null, null, true, 40, "NO_HIT"), b("300", "650", 10),
                    b("650", "700", 40), b("700", "750", 65), b("750", "800", 85), b("800", null, 100))),
            new Param("AGE", 10, List.of(b("18", "25", 50), b("25", "36", 80), b("36", "51", 100), b("51", "61", 70),
                    b("61", null, 40))),
            new Param("FOIR_PCT", 25, List.of(b("0", "30", 100), b("30", "40", 80), b("40", "50", 60), b("50", "60", 30),
                    b("60", null, 0))),
            new Param("MAX_DPD_12M", 15, List.of(b("0", "1", 100), b("1", "31", 50), b("31", "61", 20), b("61", null, 0))),
            new Param("ENQUIRIES_6M", 10, List.of(b("0", "2", 100), b("2", "4", 70), b("4", "7", 40), b("7", null, 10)))),
            List.of(new Grade("A", d("85"), "NORMAL", d("0")), new Grade("B", d("70"), "NORMAL", d("0")),
                    new Grade("C", d("55"), "RISK_PREMIUM", d("1.00")), new Grade("D", d("40"), "RISK_PREMIUM", d("2.00")),
                    new Grade("E", d("0"), "AUTO_REJECT", d("0"))));

    @ParameterizedTest(name = "score={0} age={1} foir={2} dpd={3} enq={4} -> {5} {6}")
    @CsvSource(nullValues = "NULL", value = {
            // bureau, age, foir%, dpd, enquiries, total, grade   (hand-computed: sum(points*weight)/100)
            "812, 40, 20.48, 0, 1, 100.00, A",      // 4000+1000+2500+1500+1000 = 10000
            "720, 30, 45.00, 0, 2, 71.00, B",       // 2600+800+1500+1500+700 = 7100
            "680, 30, 55.00, 30, 3, 46.00, D",      // 1600+800+750+750+700 = 4600
            "NULL, 23, 35.00, 0, 0, 66.00, C",      // NTC: 1600+500+2000+1500+1000 = 6600
            "610, 62, 72.00, 90, 9, 9.00, E"})      // 400+400+0+0+100 = 900
    void gradesHandComputedCases(String score, String age, String foir, String dpd, String enq, String total,
            String grade) {
        Map<String, BigDecimal> v = new HashMap<>();
        v.put("BUREAU_SCORE", d(score));
        v.put("AGE", d(age));
        v.put("FOIR_PCT", d(foir));
        v.put("MAX_DPD_12M", d(dpd));
        v.put("ENQUIRIES_6M", d(enq));
        var r = ScorecardEngine.evaluate(STD, v);
        assertThat(r.total()).isEqualByComparingTo(total);
        assertThat(r.grade()).isEqualTo(grade);
        assertThat(r.breakdown()).hasSize(5);
    }

    @Test
    void boundariesAreHalfOpen() {
        Map<String, BigDecimal> v = new HashMap<>(Map.of("BUREAU_SCORE", d("750"), "AGE", d("36"), "FOIR_PCT", d("30"),
                "MAX_DPD_12M", d("0"), "ENQUIRIES_6M", d("2")));
        var r = ScorecardEngine.evaluate(STD, v);
        assertThat(r.breakdown().get(0).points()).as("750 falls in 750-800").isEqualTo(85);
        assertThat(r.breakdown().get(2).points()).as("FOIR 30 falls in 30-40").isEqualTo(80);
        assertThat(r.decision()).isEqualTo("NORMAL");
    }

    @Test
    void missingValueWithoutMissingBandFailsLoudly() {
        assertThatThrownBy(() -> ScorecardEngine.evaluate(STD, new HashMap<>()))
                .hasMessageContaining("No band of AGE");
    }
}
