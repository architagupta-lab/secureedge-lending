package in.secureedge.lending.los.kyc.service;

public final class KycErrors {
    public static final String WRONG_STAGE = "KYC-101";
    public static final String UNKNOWN_APPLICANT = "KYC-102";
    public static final String NOT_OVERRIDABLE = "KYC-103";
    public static final String MAKER_CHECKER = "KYC-104";
    public static final String INCOMPLETE = "KYC-105";
    public static final String BANK_DETAILS_REQUIRED = "KYC-106";
    public static final String USE_AADHAAR_FLOW = "KYC-107";
    public static final String AADHAAR_INVALID = "KYC-108";
    public static final String AADHAAR_THROTTLED = "KYC-109";
    public static final String AADHAAR_CONSENT = "KYC-110";
    public static final String AADHAAR_OTP_CLOSED = "KYC-111";
    public static final String NOT_FOUND = "KYC-404";

    private KycErrors() {
    }
}
