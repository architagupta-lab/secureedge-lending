package in.secureedge.lending.platform.privacy.api;

/** Consent register access for other modules. Purposes: KYC_VERIFICATION, BUREAU_PULL, AI_PROCESSING, WHATSAPP, MARKETING. */
public interface PrivacyApi {

    /**
     * Records a consent the customer gave in another flow (e.g. the bureau consent captured in credit assessment), linked to
     * the newest privacy notice the customer acknowledged, if any. {@code source} names the flow (e.g. "LOS").
     */
    void recordConsent(Long customerId, String purpose, String mode, String reference, Long applicationId, String source,
            Long userId);

    /** True when the customer's latest consent for the purpose is withdrawn (processing for it must stop). */
    boolean isWithdrawn(Long customerId, String purpose);
}
