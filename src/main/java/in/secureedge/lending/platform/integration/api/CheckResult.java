package in.secureedge.lending.platform.integration.api;

/**
 * Result of one external check.
 *
 * @param nameReturned  name held by the source (PAN register, bank, UPI), null if none
 * @param vendorRef     vendor transaction id, for disputes and reconciliation
 * @param apiLogId      int_api_log row of the final attempt (links business record to raw call)
 * @param message       short human-readable reason for non-VERIFIED outcomes
 */
public record CheckResult(VerificationStatus status, String nameReturned, String vendorRef, Long apiLogId,
        String message) {
}
