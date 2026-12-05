package in.secureedge.lending.los.documentation.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Lender details printed on the KFS / letters (Blueprint 12.3: grievance officer on every communication).
 * Set per bank in configuration; dev defaults are placeholders.
 *
 * @param coolingOffDays look-up / cooling-off period during which the borrower may exit by repaying
 *                       principal and proportionate APR without penalty (RBI Digital Lending Directions)
 */
@ConfigurationProperties(prefix = "secureedge.bank")
public record BankProperties(String name, String address, String grievanceOfficer, String grievancePhone,
        String grievanceEmail, Integer coolingOffDays, Integer otpValidityMinutes) {

    public BankProperties {
        name = name == null ? "SecureEdge Demo Bank" : name;
        address = address == null ? "Head Office, Patna, Bihar" : address;
        grievanceOfficer = grievanceOfficer == null ? "Grievance Redressal Officer" : grievanceOfficer;
        grievancePhone = grievancePhone == null ? "1800-000-0000" : grievancePhone;
        grievanceEmail = grievanceEmail == null ? "grievance@example.com" : grievanceEmail;
        coolingOffDays = coolingOffDays == null ? 3 : coolingOffDays;
        otpValidityMinutes = otpValidityMinutes == null ? 10 : otpValidityMinutes;
    }
}
