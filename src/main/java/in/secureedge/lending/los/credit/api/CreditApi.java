package in.secureedge.lending.los.credit.api;

import java.math.BigDecimal;
import java.util.Map;
import java.util.Optional;

public interface CreditApi {

    /**
     * Flat context for policy rules (variables listed in RulesService.CONTEXT_VARIABLES), built from the
     * latest assessment. Empty when no assessment exists.
     */
    Optional<Map<String, Object>> policyContext(Long applicationId);

    Optional<CreditSnapshot> snapshot(Long applicationId);

    /** Total market value of collateral recorded on the application (null when none) - for NPA provisioning. */
    BigDecimal collateralValue(Long applicationId);

    /** Latest assessment results needed downstream (sanction defaults, limits). */
    record CreditSnapshot(BigDecimal eligibleAmount, BigDecimal foirPct, String grade, BigDecimal scoreTotal,
            BigDecimal roiPremium, BigDecimal cardRate, BigDecimal indicativeRoi) {
    }
}
