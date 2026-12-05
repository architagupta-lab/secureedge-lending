package in.secureedge.lending.platform.integration.client.whatsapp;

import in.secureedge.lending.platform.integration.api.WhatsAppPort;
import in.secureedge.lending.platform.integration.service.ApiCallLogger;
import in.secureedge.lending.platform.integration.client.HmacSigner;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Development WhatsApp BSP: keeps the last message per number in memory. Replace with the bank's BSP adapter. */
@Component
@ConditionalOnProperty(prefix = "secureedge.integration.whatsapp", name = "mode", havingValue = "mock", matchIfMissing = true)
public class MockWhatsAppAdapter implements WhatsAppPort {

    private final Map<String, String> last = new ConcurrentHashMap<>();
    private final HmacSigner signer;
    private final ApiCallLogger log;

    MockWhatsAppAdapter(@Value("${secureedge.integration.whatsapp.callback-secret:dev-whatsapp-callback-secret}") String secret,
            ApiCallLogger log) {
        this.signer = new HmacSigner(secret);
        this.log = log;
    }

    @Override
    public String sendTemplate(String mobile, String providerTemplateId, String language, List<String> params,
            String renderedText, String referenceId) {
        return record(mobile, renderedText, referenceId, "template:" + providerTemplateId);
    }

    @Override
    public String sendSessionText(String mobile, String text, String referenceId) {
        return record(mobile, text, referenceId, "session");
    }

    private String record(String mobile, String text, String referenceId, String kind) {
        last.put(mobile, text);
        String id = "MOCKWA-" + UUID.randomUUID().toString().substring(0, 12);
        log.log("WHATSAPP_MOCK", "send", referenceId, 1, "{\"kind\":\"" + kind + "\"}", "{\"id\":\"" + id + "\"}", 200,
                "SENT", null, 5);
        return id;
    }

    @Override
    public boolean verifyCallback(String rawBody, String signatureHeader) {
        return signer.verify(rawBody, signatureHeader);
    }

    public String sign(String rawBody) {
        return signer.sign(rawBody);
    }

    public String lastMessage(String mobile) {
        return last.get(mobile);
    }
}
