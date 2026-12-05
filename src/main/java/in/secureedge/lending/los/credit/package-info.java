/**
 * LOS stage 4: credit assessment (Blueprint 4.1 stage 4, 10.6, 10.7). Consent-gated bureau pull with
 * reuse inside the validity window, obligations from the bureau report, collateral, eligibility
 * (FOIR / LTV / reverse EMI) and the configurable scorecard. Completes CREDIT_ASSESSMENT -> UNDERWRITING,
 * or rejects when the scorecard grade is in the auto-reject band.
 */
@ApplicationModule(displayName = "LOS Credit")
package in.secureedge.lending.los.credit;

import org.springframework.modulith.ApplicationModule;
