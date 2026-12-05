package in.secureedge.lending.platform.rules.api;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

public interface RulesApi {

    /**
     * Evaluates every applicable rule (latest active version effective on {@code onDate}; a product
     * rule overrides the default rule with the same code). Never throws for a bad rule: it returns
     * result ERROR, which callers treat as a failure (fail safe).
     */
    List<RuleOutcome> evaluate(String productCode, LocalDate onDate, Map<String, Object> context);

    /**
     * @param result   PASS, FAIL or ERROR (expression could not be evaluated - treated as FAIL)
     * @param severity HARD_REJECT or DEVIATION
     * @param level    deviation level 1-3 (null for HARD_REJECT)
     * @param actual   the values of the variables the expression used, e.g. "bureauScore=694"
     */
    record RuleOutcome(String ruleCode, int version, String description, String expression, String severity,
            Integer level, String rejectReasonCode, String result, String actual) {

        public boolean failed() {
            return !"PASS".equals(result);
        }
    }
}
