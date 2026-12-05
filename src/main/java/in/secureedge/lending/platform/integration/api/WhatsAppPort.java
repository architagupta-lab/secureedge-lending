package in.secureedge.lending.platform.integration.api;

import java.util.List;

/**
 * WhatsApp Business API through a BSP (Blueprint 16.4 / 16.5). Outside the customer's 24-hour session only
 * Meta-approved templates may be sent; free text is allowed only inside an open session (the customer wrote to us).
 */
public interface WhatsAppPort {

    /** @return provider message id */
    String sendTemplate(String mobile, String providerTemplateId, String language, List<String> params, String renderedText,
            String referenceId);

    /** Free-text reply inside the 24-hour customer-service window. @return provider message id */
    String sendSessionText(String mobile, String text, String referenceId);

    /** False when no provider is configured for this channel (mode "none"): journeys skip it or use the fallback. */
    default boolean available() {
        return true;
    }

    /** Verifies the BSP webhook signature (HMAC over the raw body). */
    boolean verifyCallback(String rawBody, String signatureHeader);
}
