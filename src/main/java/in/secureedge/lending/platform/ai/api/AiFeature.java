package in.secureedge.lending.platform.ai.api;

/**
 * Every AI feature of Blueprint 16.2 (LOS) and 16.3 (LMS). {@code recommendedMode} is the Blueprint's target mode; the
 * effective mode is always configuration and defaults to OFF (16.9 Definition of Done). {@code customerFacing}
 * features also need the customer's DPDP consent and a "talk to a human" opt-out; {@code customerText} features
 * receive customer-supplied text and get the prompt-injection check.
 */
public enum AiFeature {
    // ---- 16.2 Pre-disbursal (LOS)
    DOC_CLASSIFICATION(AiMode.AUTO, false, false),
    DOC_EXTRACTION(AiMode.ASSIST, false, false),
    DOC_TAMPER_DETECTION(AiMode.ASSIST, false, false),
    FACE_MATCH_LIVENESS(AiMode.ASSIST, false, false),
    SMART_NAME_MATCH(AiMode.AUTO, false, false),
    BANK_STATEMENT_ANALYSIS(AiMode.ASSIST, false, false),
    GST_ITR_ANALYSIS(AiMode.ASSIST, false, false),
    BUREAU_SUMMARY(AiMode.ASSIST, false, false),
    ML_RISK_SCORE(AiMode.SHADOW, false, false),
    APPLICATION_FRAUD(AiMode.ASSIST, false, false),
    FIELD_PHOTO_CHECK(AiMode.ASSIST, false, false),
    COLLATERAL_CHECK(AiMode.ASSIST, false, false),
    APPRAISAL_NOTE_DRAFT(AiMode.ASSIST, false, false),
    POLICY_EXPLAINER(AiMode.ASSIST, false, false),
    SANCTION_CONSISTENCY(AiMode.AUTO, false, false),
    KFS_EXPLAINER(AiMode.ASSIST, true, true),
    PRE_DISBURSAL_READINESS(AiMode.AUTO, false, false),
    APPLICATION_ASSISTANT(AiMode.ASSIST, true, true),
    // ---- 16.3 Post-disbursal (LMS)
    EMI_REMINDER_ORCHESTRATION(AiMode.AUTO, true, false),
    VOICE_AGENT(AiMode.ASSIST, true, true),
    WHATSAPP_BOT(AiMode.AUTO, true, true),
    EMAIL_TRIAGE(AiMode.ASSIST, false, true),
    PAYMENT_PROOF_READING(AiMode.ASSIST, false, true),
    UNIDENTIFIED_RECEIPT_MATCH(AiMode.ASSIST, false, false),
    NACH_BOUNCE_PREDICTION(AiMode.SHADOW, false, false),
    EARLY_WARNING(AiMode.ASSIST, false, false),
    COLLECTION_PRIORITISATION(AiMode.ASSIST, false, false),
    FIELD_AGENT_ASSISTANT(AiMode.ASSIST, false, false),
    CALL_MONITORING(AiMode.AUTO, false, false),
    COMPLAINT_SENTIMENT(AiMode.AUTO, false, true),
    RESTRUCTURE_RECOMMENDATION(AiMode.ASSIST, false, false),
    SERVICING_FRAUD(AiMode.ASSIST, false, false),
    RETENTION_TOPUP(AiMode.ASSIST, false, false),
    PORTFOLIO_QA(AiMode.ASSIST, false, true),
    LETTER_DRAFTING(AiMode.ASSIST, false, false);

    private final AiMode recommendedMode;
    private final boolean customerFacing;
    private final boolean customerText;

    AiFeature(AiMode recommendedMode, boolean customerFacing, boolean customerText) {
        this.recommendedMode = recommendedMode;
        this.customerFacing = customerFacing;
        this.customerText = customerText;
    }

    public AiMode recommendedMode() {
        return recommendedMode;
    }

    public boolean customerFacing() {
        return customerFacing;
    }

    public boolean customerText() {
        return customerText;
    }
}
