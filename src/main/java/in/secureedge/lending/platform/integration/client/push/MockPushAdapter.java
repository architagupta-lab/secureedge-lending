package in.secureedge.lending.platform.integration.client.push;

import in.secureedge.lending.platform.integration.api.PushPort;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Development push gateway (in memory). */
@Component
@ConditionalOnProperty(prefix = "secureedge.integration.push", name = "mode", havingValue = "mock", matchIfMissing = true)
public class MockPushAdapter implements PushPort {

    private final Map<String, String> last = new ConcurrentHashMap<>();

    @Override
    public String send(String deviceToken, String title, String body, String referenceId) {
        last.put(deviceToken, title + "\n" + body);
        return "MOCKPUSH-" + UUID.randomUUID().toString().substring(0, 12);
    }

    public String lastPush(String deviceToken) {
        return last.get(deviceToken);
    }
}
