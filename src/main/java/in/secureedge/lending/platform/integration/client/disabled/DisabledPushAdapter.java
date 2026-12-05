package in.secureedge.lending.platform.integration.client.disabled;

import in.secureedge.lending.platform.integration.api.PushPort;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** No mobile-app push gateway configured. */
@Component
@ConditionalOnProperty(prefix = "secureedge.integration.push", name = "mode", havingValue = "none")
class DisabledPushAdapter implements PushPort {

    @Override
    public boolean available() {
        return false;
    }

    @Override
    public String send(String deviceToken, String title, String body, String referenceId) {
        throw new IllegalStateException("Push is not configured");
    }
}
