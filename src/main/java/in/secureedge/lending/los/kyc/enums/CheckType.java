package in.secureedge.lending.los.kyc.enums;

/**
 * Checks available today. A new check is a value here plus a branch in KycService. AADHAAR_OTP has its own two-step flow
 * (AadhaarKycService), CHEQUE_OCR needs the cheque image (POST /kyc/cheque-ocr), FRMS (task 41) is a fraud screening: it is not
 * a required check by default, but an ALERT or a hard hit stops KYC completion until an officer decides.
 */
public enum CheckType {
    PAN(true), UPI_NAME(true), PENNY_DROP(true), IFSC(false), AADHAAR_OTP(true), CKYC(true), CHEQUE_OCR(true), FRMS(false);

    private final boolean nameMatched;

    CheckType(boolean nameMatched) {
        this.nameMatched = nameMatched;
    }

    /** Whether the returned name is scored against the applicant's name. */
    public boolean isNameMatched() {
        return nameMatched;
    }
}
