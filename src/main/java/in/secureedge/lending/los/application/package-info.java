/**
 * LOS stage 1: application capture (Blueprint 4.1). Owns los_application, los_applicant,
 * los_employment_income and los_status_history. Status changes only through
 * {@link in.secureedge.lending.los.application.model.ApplicationStateMachine}.
 */
@ApplicationModule(displayName = "LOS Application")
package in.secureedge.lending.los.application;

import org.springframework.modulith.ApplicationModule;
