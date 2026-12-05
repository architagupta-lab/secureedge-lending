package in.secureedge.lending.platform.integration.client.email;

import in.secureedge.lending.platform.integration.api.EmailPort;
import in.secureedge.lending.platform.integration.service.ApiCallLogger;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Development mail gateway: keeps the last mail per recipient in memory. Replace with SMTP / the bank's relay. */
@Component
@ConditionalOnProperty(prefix = "secureedge.integration.email", name = "mode", havingValue = "mock", matchIfMissing = true)
public class MockEmailAdapter implements EmailPort {

    private final Map<String, String> lastByRecipient = new ConcurrentHashMap<>();
    private final Map<String, java.util.List<String>> attachmentsByRecipient = new ConcurrentHashMap<>();
    private final ApiCallLogger log;

    MockEmailAdapter(ApiCallLogger log) {
        this.log = log;
    }

    @Override
    public String send(String to, String subject, String body, String referenceId) {
        lastByRecipient.put(to, subject + "\n" + body);
        String id = "MOCKMAIL-" + UUID.randomUUID().toString().substring(0, 8);
        log.log("EMAIL_MOCK", "send", referenceId, 1, "{\"subject\":\"" + subject.replace("\"", "'") + "\"}",
                "{\"id\":\"" + id + "\"}", 200, "SENT", null, 5);
        return id;
    }

    @Override
    public String send(String to, String subject, String body, String referenceId, java.util.List<Attachment> attachments) {
        String id = send(to, subject, body, referenceId);
        attachmentsByRecipient.put(to, attachments.stream().map(Attachment::fileName).toList());
        return id;
    }

    public java.util.List<String> lastAttachments(String to) {
        return attachmentsByRecipient.getOrDefault(to, java.util.List.of());
    }

    public String lastMail(String to) {
        return lastByRecipient.get(to);
    }
}
