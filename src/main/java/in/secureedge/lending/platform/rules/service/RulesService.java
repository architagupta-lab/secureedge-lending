package in.secureedge.lending.platform.rules.service;

import in.secureedge.lending.platform.audit.api.AuditApi;
import in.secureedge.lending.platform.common.exception.BusinessException;
import in.secureedge.lending.platform.rules.api.RulesApi;
import in.secureedge.lending.platform.rules.model.PolicyRule;
import in.secureedge.lending.platform.rules.repository.PolicyRuleRepository;
import in.secureedge.lending.platform.rules.model.SafeExpressionEvaluator;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Rule evaluation and rule maintenance (new versions only). */
@Service
@RequiredArgsConstructor
public class RulesService implements RulesApi {

    /** Variables a rule may use. Keep in sync with the context builder in los.credit (CreditApi.policyContext). */
    public static final List<String> CONTEXT_VARIABLES = List.of("requestedAmount", "tenureMonths", "tenureYears",
            "applicantAge", "ageAtMaturity", "bureauScore", "maxDpd12m", "enquiries6m", "adverseHistory", "foirPct",
            "maxFoirPct", "ltvPct", "maxLtvPct", "eligibleAmount", "monthlyIncome", "scoreTotal", "secured",
            "kycOverridden", "coApplicants");

    private final PolicyRuleRepository rules;
    private final AuditApi audit;

    @Override
    @Transactional(readOnly = true)
    public List<RuleOutcome> evaluate(String productCode, LocalDate onDate, Map<String, Object> context) {
        Map<String, PolicyRule> effective = new LinkedHashMap<>();
        for (PolicyRule r : rules.findCandidates(productCode, onDate)) {
            PolicyRule current = effective.get(r.getRuleCode());
            // product-specific beats default; within the same scope the highest version wins (query order)
            if (current == null || (current.getProductCode() == null && r.getProductCode() != null)) {
                effective.put(r.getRuleCode(), r);
            }
        }
        List<RuleOutcome> out = new ArrayList<>();
        for (PolicyRule r : effective.values()) {
            String result;
            String actual = SafeExpressionEvaluator.actualValues(r.getExpression(), context);
            try {
                result = SafeExpressionEvaluator.evaluate(r.getExpression(), context) ? "PASS" : "FAIL";
            } catch (RuntimeException e) {
                result = "ERROR";
                actual = actual + " (" + e.getClass().getSimpleName() + ")";
            }
            out.add(new RuleOutcome(r.getRuleCode(), r.getRuleVersion(), r.getDescription(), r.getExpression(),
                    r.getSeverity(), r.getDeviationLevel(), r.getRejectReasonCode(), result, actual));
        }
        return out;
    }

    @Transactional(readOnly = true)
    public List<PolicyRule> listAll() {
        return rules.findAllByOrderByRuleCodeAscProductCodeAscRuleVersionDesc();
    }

    /** Adds a new version of a rule (or the first). The expression is test-evaluated against a sample context. */
    @Transactional
    public PolicyRule addVersion(String productCode, String code, String description, String expression,
            String severity, Integer level, String rejectReasonCode, LocalDate effectiveFrom) {
        if ("DEVIATION".equals(severity) && (level == null || level < 1 || level > 3)) {
            throw new BusinessException("RUL-101", "Deviation rules need a level 1-3");
        }
        if ("HARD_REJECT".equals(severity) && rejectReasonCode == null) {
            throw new BusinessException("RUL-102", "Hard-reject rules need a rejection reason code");
        }
        try {
            Map<String, Object> sample = new LinkedHashMap<>();
            CONTEXT_VARIABLES.forEach(v -> sample.put(v, v.endsWith("History") || v.equals("secured")
                    || v.equals("kycOverridden") ? Boolean.FALSE : java.math.BigDecimal.ONE));
            SafeExpressionEvaluator.evaluate(expression, sample);
        } catch (RuntimeException e) {
            throw new BusinessException("RUL-103", "Invalid expression: " + e.getMessage());
        }
        int version = rules.maxVersion(code, productCode).orElse(0) + 1;
        PolicyRule saved = rules.save(new PolicyRule(productCode, code, version, description, expression, severity,
                "DEVIATION".equals(severity) ? level : null, rejectReasonCode, effectiveFrom, true));
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("ruleCode", code);
        v.put("version", version);
        v.put("expression", expression);
        v.put("severity", severity);
        v.put("level", level);
        v.put("productCode", productCode);
        audit.record("CFG_POLICY_RULE", saved.getId(), "NEW_VERSION", null, v);
        return saved;
    }
}
