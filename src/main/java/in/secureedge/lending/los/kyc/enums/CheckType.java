package in.secureedge.lending.los.kyc.enums;

/**
 * Checks available today. CKYC and CHEQUE_OCR (Blueprint 4.1) are added with their adapters in a later phase; add the
 * value here and a branch in KycService. AADHAAR_OTP has its own two-step flow (AadhaarKycService).
 */
public enum CheckType {
    PAN(true), UPI_NAME(true), PENNY_DROP(true), IFSC(false), AADHAAR_OTP(true), CKYC(true);

    private final boolean nameMatched;

    CheckType(boolean nameMatched) {
        this.nameMatched = nameMatched;
    }

    /** Whether the returned name is scored against the applicant's name. */
    public boolean isNameMatched() {
        return nameMatched;
    }
}
