package in.secureedge.lending.los.kyc.api;

/** Contains the full account number: callers must not log it. */
public record VerifiedBankAccount(Long applicantId, String accountNumber, String ifsc, String accountHolderName) {

    @Override
    public String toString() {
        return "VerifiedBankAccount[masked]";
    }
}
