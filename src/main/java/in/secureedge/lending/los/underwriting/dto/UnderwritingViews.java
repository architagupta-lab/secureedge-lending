package in.secureedge.lending.los.underwriting.dto;

import in.secureedge.lending.los.credit.api.CreditApi.CreditSnapshot;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

public final class UnderwritingViews {

    private UnderwritingViews() {
    }

    public record Summary(Long applicationId, String applicationStatus, int policyRun, List<RuleView> rules,
            List<DeviationView> deviations, NoteView appraisal, CreditSnapshot credit, List<String> blockers,
            Actions actions) {
    }

    public record RuleView(String ruleCode, int version, String description, String expression, String severity,
            Integer level, String result, String actual) {
    }

    public record DeviationView(Long id, String ruleCode, int level, String description, String actual,
            String justification, String status, String decidedByName, Instant decidedAt, String decisionRemarks,
            boolean canDecide) {
    }

    public record NoteView(String recommendation, BigDecimal recommendedAmount, int recommendedTenure, String notes,
            String analystName, Instant at) {
    }

    public record Actions(boolean canPolicyCheck, boolean canAppraise, boolean canSubmit) {
    }
}
