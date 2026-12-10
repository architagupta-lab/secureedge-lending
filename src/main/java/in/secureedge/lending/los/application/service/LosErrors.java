package in.secureedge.lending.los.application.service;

/** Error codes for LOS application capture (LOS-1xx). Documented in docs/ERROR_CODES.md. */
public final class LosErrors {
    public static final String NOT_FOUND = "LOS-404";
    public static final String PRODUCT_NOT_AVAILABLE = "LOS-101";
    public static final String AMOUNT_OUT_OF_RANGE = "LOS-102";
    public static final String TENURE_OUT_OF_RANGE = "LOS-103";
    public static final String DUPLICATE_APPLICATION = "LOS-104";
    public static final String UNKNOWN_BRANCH = "LOS-105";
    public static final String INVALID_PURPOSE = "LOS-106";
    public static final String INVALID_REASON = "LOS-107";
    public static final String INCOMPLETE_APPLICATION = "LOS-108";
    public static final String APPLICANT_AGE = "LOS-109";
    /** Task 38: the primary applicant needs a current address before submission. */
    public static final String ADDRESS_REQUIRED = "LOS-114";
    /** Task 38: the bank does not take applications from a negative-area pincode. */
    public static final String NEGATIVE_AREA = "LOS-115";
    /** Task 38: the pincode is outside the bank's service area. */
    public static final String NOT_SERVICEABLE = "LOS-116";

    private LosErrors() {
    }
}
