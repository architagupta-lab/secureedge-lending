/**
 * LMS asset classification and provisioning (Blueprint 5.1.5, 10.5, 13.1 #7, RBI IRACP): borrower-level
 * SMA / NPA classification from cfg_asset_class_rule after DPD each EOD, NPA ageing, upgrade only on full
 * clearance, and month-end provisioning from cfg_provision_rate with GL (provision expense / reserve).
 */
@ApplicationModule(displayName = "LMS Asset Classification")
package in.secureedge.lending.lms.assetclassification;

import org.springframework.modulith.ApplicationModule;
