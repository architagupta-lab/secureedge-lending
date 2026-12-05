package in.secureedge.lending.los.underwriting.api;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.Set;

public interface UnderwritingApi {

    Optional<Appraisal> latestAppraisal(Long applicationId);

    /** Highest level among APPROVED deviations of the current run (0 = none). Sets the sanction authority. */
    int maxApprovedDeviationLevel(Long applicationId);

    /** Rule codes of APPROVED deviations of the current run (e.g. WITHIN_ELIGIBILITY). */
    Set<String> approvedDeviationRules(Long applicationId);

    record Appraisal(Long analystId, String recommendation, BigDecimal recommendedAmount, int recommendedTenure,
            String notes) {
    }
}
