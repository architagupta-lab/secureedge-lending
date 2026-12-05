package in.secureedge.lending.los.kyc.enums;

/**
 * Checks available in this phase. AADHAAR_OTP, CKYC and CHEQUE_OCR (Blueprint 4.1) are added with
 * their adapters in a later phase; add the value here and a branch in KycService.
 */
public enum CheckType {
    PAN(true), UPI_NAME(true), PENNY_DROP(true), IFSC(false);

    private final boolean nameMatched;

    CheckType(boolean nameMatched) {
        this.nameMatched = nameMatched;
    }

    /** Whether the returned name is scored against the applicant's name. */
    public boolean isNameMatched() {
        return nameMatched;
    }
}
