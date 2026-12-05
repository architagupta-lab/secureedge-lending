package in.secureedge.lending.platform.common.config;

import jakarta.validation.constraints.NotBlank;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Keys for PII column encryption. Both are Base64-encoded 32-byte keys supplied via environment
 * (Vault in prod). Never commit real keys. Generate with: {@code openssl rand -base64 32}
 */
@Validated
@ConfigurationProperties(prefix = "secureedge.crypto")
public record CryptoProperties(@NotBlank String piiKey, @NotBlank String hashKey) {
}
