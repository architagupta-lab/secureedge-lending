package in.secureedge.lending.platform.integration.client.disabled;

import in.secureedge.lending.platform.integration.api.WhatsAppPort;
import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** No WhatsApp BSP configured (production default until the bank's BSP adapter is added). */
@Component
@ConditionalOnProperty(prefix = "secureedge.integration.whatsapp", name = "mode", havingValue = "none")
class DisabledWhatsAppAdapter implements WhatsAppPort {

    @Override
    public boolean available() {
        return false;
    }

    @Override
    public String sendTemplate(String mobile, String providerTemplateId, String language, List<String> params, String renderedText,
            String referenceId) {
        throw new IllegalStateException("WhatsApp is not configured");
    }

    @Override
    public String sendSessionText(String mobile, String text, String referenceId) {
        throw new IllegalStateException("WhatsApp is not configured");
    }

    @Override
    public boolean verifyCallback(String rawBody, String signatureHeader) {
        return false;
    }
}
