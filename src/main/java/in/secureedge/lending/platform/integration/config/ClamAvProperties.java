package in.secureedge.lending.platform.integration.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param mode "clamav" (default; requires a clamd daemon) or "none" (developer laptops only - the
 *             prod profile forces clamav).
 */
@ConfigurationProperties(prefix = "secureedge.integration.antivirus")
public record ClamAvProperties(String mode, String host, Integer port, Duration timeout) {

    public ClamAvProperties {
        mode = mode == null || mode.isBlank() ? "clamav" : mode;
        host = host == null || host.isBlank() ? "localhost" : host;
        port = port == null ? 3310 : port;
        timeout = timeout == null ? Duration.ofSeconds(30) : timeout;
    }
}
