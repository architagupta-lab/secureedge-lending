package in.secureedge.lending.platform.rules;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import in.secureedge.lending.platform.rules.model.SafeExpressionEvaluator;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class SafeExpressionEvaluatorTest {

    static Map<String, Object> ctx() {
        Map<String, Object> m = new HashMap<>();
        m.put("bureauScore", 694);
        m.put("applicantAge", new BigDecimal("39"));
        m.put("tenureYears", new BigDecimal("3"));
        m.put("foirPct", new BigDecimal("21.12"));
        m.put("maxFoirPct", new BigDecimal("50"));
        m.put("adverseHistory", false);
        m.put("ltvPct", null);
        return m;
    }

    @ParameterizedTest(name = "{0} -> {1}")
    @CsvSource(delimiter = '|', value = {
            "bureauScore >= 700 | false",
            "bureauScore != null and bureauScore >= 650 | true",
            "applicantAge + tenureYears <= 60 | true",
            "foirPct <= maxFoirPct | true",
            "!adverseHistory | true",
            "not adverseHistory and (foirPct < 25 or bureauScore > 800) | true",
            "ltvPct == null or ltvPct <= 80 | true"})
    void evaluatesPolicyExpressions(String expr, boolean expected) {
        assertThat(SafeExpressionEvaluator.evaluate(expr, ctx())).isEqualTo(expected);
    }

    @ParameterizedTest(name = "refuses: {0}")
    @ValueSource(strings = {
            "T(java.lang.Runtime).getRuntime().exec('touch /tmp/pwned') != null",
            "new java.io.File('/etc/passwd').exists()",
            "@userService != null",
            "#root != null",
            "bureauScore.toString() == '694'",
            "bureauScore = 900",
            "{1,2}.size() > 0",
            "getClass() != null"})
    void refusesAnythingOutsideTheGrammar(String expr) {
        assertThatThrownBy(() -> SafeExpressionEvaluator.evaluate(expr, ctx()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void reportsActualValuesUsed() {
        assertThat(SafeExpressionEvaluator.actualValues("applicantAge + tenureYears <= 60 and unknownVar > 1", ctx()))
                .isEqualTo("applicantAge=39; tenureYears=3; unknownVar=<missing>");
    }

    @Test
    void missingVariableIsAnErrorNotAPass() {
        assertThatThrownBy(() -> SafeExpressionEvaluator.evaluate("notInContext > 5", ctx()))
                .isInstanceOf(RuntimeException.class);
    }
}
