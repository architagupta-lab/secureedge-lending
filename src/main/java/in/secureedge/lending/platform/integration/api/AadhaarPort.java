package in.secureedge.lending.platform.integration.api;

import java.time.LocalDate;

/**
 * Aadhaar OTP eKYC (UIDAI via a KUA/ASA). Two steps: the customer's Aadhaar-linked mobile gets an OTP, then the OTP
 * is verified. Name matching stays in los.kyc. The Aadhaar number only passes through {@link #requestOtp}; callers and
 * adapters must never log or store it, and the verified result carries a reference token instead.
 */
public interface AadhaarPort {

    /**
     * Sends the OTP. {@code nameHint} is only for the mock adapter; real adapters ignore it.
     * @param referenceId our reference for the call (application / applicant / check)
     */
    OtpRequest requestOtp(String aadhaarNumber, String nameHint, String referenceId);

    /** Verifies the OTP for a transaction started by {@link #requestOtp}. INVALID = wrong or expired OTP. */
    AadhaarResult verifyOtp(String otpTxnRef, String otp, String referenceId);

    /** @param otpTxnRef vendor OTP transaction id (null unless VERIFIED) */
    record OtpRequest(VerificationStatus status, String otpTxnRef, Long apiLogId, String message) {
    }

    /**
     * @param nameReturned   name on the Aadhaar record
     * @param dob            date of birth on the record (compared, never stored)
     * @param referenceToken vendor reference of the authentication - the only thing kept
     */
    record AadhaarResult(VerificationStatus status, String nameReturned, LocalDate dob, String referenceToken, Long apiLogId,
            String message) {
    }
}
