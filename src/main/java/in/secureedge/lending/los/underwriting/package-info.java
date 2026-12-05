/**
 * LOS stage 5: underwriting & policy check (Blueprint 4.1 stage 5, 10.8). Runs the policy rules
 * (platform.rules) on the credit context, turns failed DEVIATION rules into deviations (L1-L3) that the
 * analyst justifies, records the appraisal note, and routes the case: deviations -> DEVIATION_APPROVAL
 * (decided within delegation, maker-checker) -> PENDING_SANCTION.
 */
@ApplicationModule(displayName = "LOS Underwriting")
package in.secureedge.lending.los.underwriting;

import org.springframework.modulith.ApplicationModule;
