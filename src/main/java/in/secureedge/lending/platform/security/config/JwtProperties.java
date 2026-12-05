package in.secureedge.lending.platform.security.config;

import jakarta.validation.constraints.NotBlank;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * JWT settings. {@code secret} must be at least 32 bytes (Base64); supply via JWT_SECRET env var.
 * Access tokens live 15 minutes, refresh tokens 8 hours by default (Blueprint 12.1).
 */
@Validated
@ConfigurationProperties(prefix = "secureedge.security.jwt")
public record JwtProperties(@NotBlank String secret, @NotBlank String issuer, Duration accessTokenTtl,
        Duration refreshTokenTtl) {

    public JwtProperties {
        accessTokenTtl = accessTokenTtl == null ? Duration.ofMinutes(15) : accessTokenTtl;
        refreshTokenTtl = refreshTokenTtl == null ? Duration.ofHours(8) : refreshTokenTtl;
    }
}
