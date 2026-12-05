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
}
