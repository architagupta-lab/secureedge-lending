/**
 * LOS stage 7: documentation (Blueprint 4.1 stage 7, 4.4). On sanction: sanction letter, KFS (APR,
 * all-in cost, schedule) and loan agreement generated as PDFs from templates. Customer accepts the KFS
 * with an OTP (time, IP, device stored) -> CUSTOMER_ACCEPTED -> DOCUMENTATION. The agreement is eSigned
 * (Aadhaar eSign ASP) only after KFS acceptance -> PRE_DISBURSAL_CHECK. e-NACH / UPI AutoPay mandate
 * registered on the penny-drop-verified account.
 */
@ApplicationModule(displayName = "LOS Documentation")
package in.secureedge.lending.los.documentation;

import org.springframework.modulith.ApplicationModule;
