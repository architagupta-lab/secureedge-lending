/**
 * LMS charges (Blueprint 7.1 lms/charges, 5.4, RBI penal-charges directions): bounce and late-payment
 * (penal) charges from cfg_product_charge, tracked separately (lms_charge), never capitalised into
 * principal or interest, appropriated first. EOD #5 PenalChargeJob levies the late-payment charge once
 * per instalment the day it becomes overdue. GST on these charges is configuration (gst_applicable).
 */
@ApplicationModule(displayName = "LMS Charges")
package in.secureedge.lending.lms.charges;

import org.springframework.modulith.ApplicationModule;
