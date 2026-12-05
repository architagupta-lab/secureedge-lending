/**
 * LOS stage 2: KYC and verification (Blueprint 4.1 stage 2). Runs PAN / penny-drop / mobile-UPI /
 * IFSC checks through platform.integration ports, scores names, lets an officer review partial or
 * failed results (maker-checker), and completes KYC (KYC_PENDING -> KYC_VERIFIED -> DOCS_PENDING) or
 * rejects the application. Every result is stored in los_kyc_verification with a link to int_api_log.
 */
@ApplicationModule(displayName = "LOS KYC")
package in.secureedge.lending.los.kyc;

import org.springframework.modulith.ApplicationModule;
