package in.secureedge.lending.platform.integration.client.sms;

import in.secureedge.lending.platform.integration.api.SmsPort;
import in.secureedge.lending.platform.integration.service.ApiCallLogger;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Development SMS gateway: keeps the last message per mobile in memory (read via the dev-only endpoint
 * GET /api/v1/dev/sms/last, never available in prod) and logs a masked call. Replace with the bank's
 * DLT-registered SMS provider adapter (mode=http) for UAT/prod.
 */
@Component
@ConditionalOnProperty(prefix = "secureedge.integration.sms", name = "mode", havingValue = "mock", matchIfMissing = true)
public class MockSmsAdapter implements SmsPort {

    private final Map<String, String> lastByMobile = new ConcurrentHashMap<>();
    private final ApiCallLogger log;

    MockSmsAdapter(ApiCallLogger log) {
        this.log = log;
    }

    @Override
    public String send(String mobile, String dltTemplateId, String text, String referenceId) {
        lastByMobile.put(mobile, text);
        String id = "MOCKSMS-" + UUID.randomUUID().toString().substring(0, 8);
        log.log("SMS_MOCK", "send/" + dltTemplateId, referenceId, 1, "{\"template\":\"" + dltTemplateId + "\"}",
                "{\"id\":\"" + id + "\"}", 200, "SENT", null, 5);
        return id;
    }

    public String lastMessage(String mobile) {
        return lastByMobile.get(mobile);
    }
}
