/**
 * Privacy (DPDP Act 2023, DPDP Rules 2025): versioned privacy notice and its acknowledgement, a consent register per
 * purpose with withdrawal, and data principal requests (access, correction, erasure, grievance, nomination) tracked
 * against a due date with maker-checker closure. Other modules record consents through {@code PrivacyApi}, react to
 * {@code ConsentChangedEvent}, and add their part of a customer's data summary through {@code PersonalDataContributor}.
 */
@ApplicationModule(displayName = "Privacy (DPDP)")
package in.secureedge.lending.platform.privacy;

import org.springframework.modulith.ApplicationModule;
