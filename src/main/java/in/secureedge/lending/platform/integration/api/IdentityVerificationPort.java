package in.secureedge.lending.platform.integration.api;

/**
 * Identity checks (Verify Edge). Implemented by VerifyEdgeAdapter and MockVerifyEdgeAdapter.
 * Name matching is NOT done here: the port returns the name held by the source and the business
 * module scores it, so the matching rules stay in one place (los.kyc).
 */
public interface IdentityVerificationPort {

    /**
     * PAN verification: is the PAN valid/active and what name is registered against it.
     * {@code nameHint} / {@code dob} are sent because several PAN APIs require them as inputs.
     */
    CheckResult verifyPan(String pan, String nameHint, java.time.LocalDate dob, String referenceId);

    /** Mobile -> UPI: name registered on the UPI handle(s) linked to the mobile number. */
    CheckResult mobileToUpiName(String mobile, String nameHint, String referenceId);

    /** Penny drop (Re 1 credit) / penny-less: account exists, is active, and the account holder's name. */
    CheckResult verifyBankAccount(String accountNumber, String ifsc, String nameHint, String referenceId);

    /** IFSC lookup: bank and branch for an IFSC. {@code nameReturned} = "BANK - BRANCH". */
    CheckResult lookupIfsc(String ifsc, String referenceId);

    /**
     * Cheque OCR: reads account number, IFSC, holder name and cheque number from a cheque image (JPEG / PNG / PDF). The image is
     * sent to the vendor and not kept. {@code nameHint} is only for the mock adapter; real adapters ignore it.
     */
    ChequeOcrResult ocrCheque(byte[] image, String contentType, String nameHint, String referenceId);

    /**
     * @param accountHolderName name printed on the cheque, null if not read
     * @param vendorRef         vendor transaction id
     */
    record ChequeOcrResult(VerificationStatus status, String accountNumber, String ifsc, String accountHolderName,
            String chequeNumber, String vendorRef, Long apiLogId, String message) {

        /** Account 9-18 digits and a well-formed IFSC: what a bank-account check can use. */
        public boolean readable() {
            return accountNumber != null && accountNumber.matches("^[0-9]{9,18}$")
                    && ifsc != null && ifsc.matches("^[A-Z]{4}0[A-Z0-9]{6}$");
        }

        /** A VERIFIED read that is missing the account or IFSC is an ERROR (the officer fills it in): never a pass. */
        public CheckResult toCheckResult() {
            if (status == VerificationStatus.VERIFIED && !readable()) {
                return new CheckResult(VerificationStatus.ERROR, null, vendorRef, apiLogId,
                        "The cheque could not be read completely: enter the bank details by hand");
            }
            return new CheckResult(status, accountHolderName, vendorRef, apiLogId, message);
        }

        @Override
        public String toString() {
            return "ChequeOcrResult[" + status + "]";
        }
    }
}
