/**
 * LMS servicing (Blueprint 5.1.6, 10.10): foreclosure quote and foreclosure, part-prepayment with
 * reduce-EMI / reduce-tenure rescheduling (new schedule version), recorded in lms_modification.
 * RBI: no foreclosure / prepayment charges on floating-rate loans to individuals.
 */
@ApplicationModule(displayName = "LMS Servicing")
package in.secureedge.lending.lms.servicing;

import org.springframework.modulith.ApplicationModule;
