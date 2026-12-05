/**
 * LMS closure (Blueprint 5.1.7, RBI 2023 direction on release of property documents): closes a loan when
 * everything is paid (EOD) or on foreclosure; generates the NOC, cancels the mandate, opens a refund task for
 * any excess and a document-release task due within 30 days; tracks release and the delay.
 */
@ApplicationModule(displayName = "LMS Closure")
package in.secureedge.lending.lms.closure;

import org.springframework.modulith.ApplicationModule;
