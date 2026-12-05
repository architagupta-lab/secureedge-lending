/**
 * LOS stage 6: sanction (Blueprint 4.1 stage 6, 4.4, 10.9). Decisions APPROVE / REJECT / SEND_BACK /
 * RECOMMEND within the delegation matrix with maker-checker; approval locks amount, ROI, tenure, EMI and
 * processing fee in los_sanction; changing terms creates a new sanction (re-sanction), never an edit;
 * sanctions expire after their validity.
 */
@ApplicationModule(displayName = "LOS Sanction")
package in.secureedge.lending.los.sanction;

import org.springframework.modulith.ApplicationModule;
