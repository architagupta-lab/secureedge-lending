package in.secureedge.lending.los.sanction.dto;

import in.secureedge.lending.los.sanction.api.SanctionApi.SanctionTerms;
import in.secureedge.lending.los.underwriting.api.UnderwritingApi.Appraisal;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Set;

public final class SanctionViews {

    private SanctionViews() {
    }

    public record Summary(Long applicationId, String applicationStatus, Defaults defaults, Appraisal appraisal,
            int approvedDeviationLevel, Set<String> approvedDeviations, AuthorityView requiredAuthority,
            AuthorityView myAuthority, List<SanctionView> sanctions, QueryView query, Actions actions) {
    }

    /** Pre-filled decision form: appraisal recommendation, indicative ROI (card + risk premium). */
    public record Defaults(BigDecimal amount, BigDecimal roi, int tenureMonths, BigDecimal cardRate,
            BigDecimal eligibleAmount, BigDecimal requestedAmount, int minTenure, int maxTenure) {
    }

    public record AuthorityView(String role, String branchType, BigDecimal maxAmount, int maxDeviationLevel) {
    }

    public record SanctionView(SanctionTerms terms, String sanctionedByName, Instant at, String remarks) {
    }

    public record QueryView(String query, Instant raisedAt, String response, String target, Instant resolvedAt) {
    }

    public record Actions(boolean canDecide, boolean canResolveQuery, boolean canRevise) {
    }
}
