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
    /** Task 40: no CKYC hit to download for this applicant (search first). */
    public static final String CKYC_NO_HIT = "KYC-112";
    /** Task 40: the customer's consent is needed to download the CKYC record. */
    public static final String CKYC_CONSENT = "KYC-113";
    /** Task 40: the download OTP is not pending (not requested, already used, locked or superseded). */
    public static final String CKYC_OTP_CLOSED = "KYC-114";
    /** Task 40: the CKYC record has not been downloaded. */
    public static final String CKYC_NOT_DOWNLOADED = "KYC-115";
    /** Task 40: no PAN on the customer, CKYC cannot be searched. */
    public static final String CKYC_NO_PAN = "KYC-116";
    /** Task 41: CHEQUE_OCR needs the cheque image: use /kyc/cheque-ocr. */
    public static final String USE_CHEQUE_FLOW = "KYC-117";
    /** Task 41: the cheque file is missing, empty, too large or not a JPEG / PNG / PDF. */
    public static final String CHEQUE_FILE = "KYC-118";
    public static final String NOT_FOUND = "KYC-404";

    private KycErrors() {
    }
}
