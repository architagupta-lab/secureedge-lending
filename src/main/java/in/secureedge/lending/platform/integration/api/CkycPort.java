package in.secureedge.lending.platform.integration.api;

import java.time.LocalDate;
import java.util.List;

/**
 * CKYC - Central KYC Registry (CERSAI), task 40. Search by PAN + date of birth; a hit can be downloaded after the
 * customer approves with an OTP the registry sends to the mobile registered in CKYC. Name / date-of-birth matching
 * stays in los.kyc. Upload of new customers to CKYC is not part of this port.
 */
public interface CkycPort {

    /** {@code nameHint} is only for the mock adapter; real adapters ignore it. */
    SearchResult search(String pan, LocalDate dob, String nameHint, String referenceId);

    /** Asks the registry to send the download OTP to the customer (for a search hit). */
    OtpRequest requestDownloadOtp(String searchRef, String referenceId);

    /** Downloads the KYC record with the customer's OTP. INVALID = wrong / expired OTP. */
    DownloadResult download(String otpTxnRef, String otp, String referenceId);

    /**
     * @param searchRef    registry's reference of the hit (needed to download), null unless VERIFIED
     * @param maskedCkycNo CKYC number with only the last 4 digits shown
     */
    record SearchResult(VerificationStatus status, String searchRef, String maskedCkycNo, String nameReturned,
            LocalDate kycDate, Long apiLogId, String message) {

        public CheckResult toCheckResult() {
            return new CheckResult(status, nameReturned, searchRef, apiLogId, message);
        }
    }

    record OtpRequest(VerificationStatus status, String otpTxnRef, Long apiLogId, String message) {
    }

    record DownloadResult(VerificationStatus status, CkycData record, Long apiLogId, String message) {
    }

    /** The downloaded KYC record. Personal data: encrypt at rest, never log. */
    record CkycData(String ckycNumber, String name, String fatherOrSpouseName, String gender, LocalDate dob,
            Address permanentAddress, Address correspondenceAddress, List<String> idDocuments, LocalDate kycDate) {

        @Override
        public String toString() {
            return "CkycData[masked]";
        }
    }

    record Address(String line1, String line2, String city, String district, String state, String pincode) {

        @Override
        public String toString() {
            return "Address[pincode=" + pincode + "]";
        }
    }
}
