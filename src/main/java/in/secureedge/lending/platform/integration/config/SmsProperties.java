package in.secureedge.lending.platform.integration.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * SMS gateway settings (msg24x7, https://control.msg24x7.com/swagger).
 *
 * @param mode           "mock" (default; local/dev, nothing is sent) or "http" (real SMS through msg24x7, billed)
 * @param baseUrl        https://control.msg24x7.com (env SMS_BASE_URL)
 * @param clientId       msg24x7 Client Id (Developer API page); env SMS_CLIENT_ID / Vault, never committed
 * @param apiKey         msg24x7 API Key (Developer API page); env SMS_API_KEY / Vault, never committed
 * @param senderId       DLT-approved 6-letter header, e.g. SECFTD (env SMS_SENDER_ID)
 * @param entityId       DLT Principal Entity Id (PE ID) of the company (env SMS_ENTITY_ID)
 * @param connectTimeout connect timeout (default 5s)
 * @param readTimeout    read timeout (default 15s)
 */
@ConfigurationProperties(prefix = "secureedge.integration.sms")
public record SmsProperties(String mode, String baseUrl, String clientId, String apiKey, String senderId, String entityId,
        Duration connectTimeout, Duration readTimeout) {

    public SmsProperties {
        mode = mode == null || mode.isBlank() ? "mock" : mode;
        baseUrl = baseUrl == null || baseUrl.isBlank() ? "https://control.msg24x7.com" : baseUrl;
        connectTimeout = connectTimeout == null ? Duration.ofSeconds(5) : connectTimeout;
        readTimeout = readTimeout == null ? Duration.ofSeconds(15) : readTimeout;
    }
}
