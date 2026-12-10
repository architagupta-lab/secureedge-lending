package in.secureedge.lending.platform.integration.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Verify Edge connection settings (Blueprint 7.4 rule 13: timeouts connect 5s / read 30s, retry).
 *
 * @param mode     "mock" (default; local/dev/uat without vendor) or "http"
 * @param baseUrl  https://verify.secureedge.in/api/v1/platform (env VERIFY_EDGE_BASE_URL)
 * @param clientId sent as the client-id header; from env VERIFY_EDGE_CLIENT_ID / Vault
 * @param apiKey   client secret, sent as the x-api-key header; from env VERIFY_EDGE_API_KEY / Vault
 * @param retries  extra attempts after the first on timeout / 5xx (Blueprint 11: retry 2x)
 */
@ConfigurationProperties(prefix = "secureedge.integration.verify-edge")
public record VerifyEdgeProperties(String mode, String baseUrl, String clientId, String apiKey, Duration connectTimeout,
        Duration readTimeout, Integer retries, Duration retryBackoff) {

    public VerifyEdgeProperties {
        mode = mode == null || mode.isBlank() ? "mock" : mode;
        connectTimeout = connectTimeout == null ? Duration.ofSeconds(5) : connectTimeout;
        readTimeout = readTimeout == null ? Duration.ofSeconds(30) : readTimeout;
        retries = retries == null ? 2 : retries;
        retryBackoff = retryBackoff == null ? Duration.ofMillis(500) : retryBackoff;
    }
}
