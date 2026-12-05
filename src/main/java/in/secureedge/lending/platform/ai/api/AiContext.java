package in.secureedge.lending.platform.ai.api;

/**
 * Who / what an AI call is about. Scope fields drive switch resolution; {@code consentGiven} is the customer's DPDP
 * consent for AI processing (required for customer-facing features).
 */
public record AiContext(String entityType, Long entityId, String productCode, Long branchId, String channel,
        boolean consentGiven) {

    public static AiContext of(String entityType, Long entityId, String productCode, Long branchId) {
        return new AiContext(entityType, entityId, productCode, branchId, null, false);
    }
}
