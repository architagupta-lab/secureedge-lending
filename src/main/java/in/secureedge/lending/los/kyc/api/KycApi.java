package in.secureedge.lending.los.kyc.api;

import java.util.Optional;

public interface KycApi {

    /** The primary applicant's bank account that passed penny drop (for mandate / disbursal). */
    Optional<VerifiedBankAccount> verifiedBankAccount(Long applicationId);

    /** True when any KYC result on the application was accepted by an officer override (policy deviation). */
    boolean hasOverrides(Long applicationId);
}
