package in.secureedge.lending.platform.security.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import in.secureedge.lending.platform.common.security.CurrentUser;
import in.secureedge.lending.platform.common.exception.CommonErrors;
import in.secureedge.lending.platform.common.dto.ApiResponse;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import in.secureedge.lending.platform.security.service.SessionService;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import com.nimbusds.jose.jwk.source.ImmutableSecret;

/**
 * Stateless JWT security. Authorities = the "perms" claim (MODULE:ACTION strings), checked with
 * {@code @PreAuthorize("hasAuthority('LOS_APPLICATION:CREATE')")}. Amount limits and data scope are
 * checked in services, not here (Blueprint 3).
 */
@Configuration
@EnableMethodSecurity
@EnableConfigurationProperties(JwtProperties.class)
class SecurityConfig {

    @Bean
    SecurityFilterChain api(HttpSecurity http, ObjectMapper mapper,
            @Value("${springdoc.swagger-ui.enabled:false}") boolean swaggerEnabled,
            @Value("${management.server.port:}") String managementPort) throws Exception {
        http.csrf(c -> c.disable()) // bearer tokens only, no cookies -> CSRF not applicable
                .cors(c -> { })
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .headers(h -> h
                        .httpStrictTransportSecurity(hsts -> hsts.includeSubDomains(true).maxAgeInSeconds(31536000))
                        .frameOptions(f -> f.deny())
                        .contentSecurityPolicy(csp -> csp.policyDirectives(
                                "default-src 'self'; frame-ancestors 'none'; object-src 'none'"))
                        .referrerPolicy(r -> r.policy(ReferrerPolicyHeaderWriter.ReferrerPolicy.NO_REFERRER)))
                .authorizeHttpRequests(a -> {
                    a.requestMatchers(HttpMethod.POST, "/api/v1/auth/login", "/api/v1/auth/refresh", "/api/v1/auth/2fa/verify",
                            "/api/v1/auth/2fa/resend").permitAll();
                    a.requestMatchers(HttpMethod.POST, "/api/v1/los/emi-calculator").permitAll();
                    // eSign ASP callback: authenticated by HMAC signature, not by user token
                    a.requestMatchers(HttpMethod.POST, "/api/v1/los/esign/callback").permitAll();
                    // communication / payment provider webhooks: HMAC-signed (Blueprint 11.1); unsubscribe: signed token
                    a.requestMatchers(HttpMethod.POST, "/api/v1/integrations/whatsapp/webhook", "/api/v1/integrations/voice/callback",
                            "/api/v1/integrations/payment-link/callback").permitAll();
                    a.requestMatchers(HttpMethod.GET, "/api/v1/public/communication/unsubscribe").permitAll();
                    a.requestMatchers("/actuator/health/**", "/actuator/info").permitAll();
                    // Prometheus scrapes the separate management port on the internal network (task 47); that port is never published,
                    // so it needs no token. On the API port /actuator/prometheus still needs SYSTEM:MONITOR.
                    if (managementPort != null && !managementPort.isBlank()) {
                        int port = Integer.parseInt(managementPort.trim());
                        a.requestMatchers(req -> req.getLocalPort() == port && req.getRequestURI().equals("/actuator/prometheus")).permitAll();
                    }
                    if (swaggerEnabled) {
                        a.requestMatchers("/swagger-ui/**", "/swagger-ui.html", "/v3/api-docs/**").permitAll();
                    }
                    a.requestMatchers("/actuator/**").hasAuthority("SYSTEM:MONITOR");
                    a.anyRequest().authenticated();
                })
                .oauth2ResourceServer(o -> o
                        .jwt(j -> j.jwtAuthenticationConverter(jwtAuthenticationConverter()))
                        .authenticationEntryPoint((req, res, ex) -> write(res, mapper, 401,
                                ApiResponse.error(CommonErrors.UNAUTHENTICATED, "Login required or session expired", null)))
                        .accessDeniedHandler((req, res, ex) -> write(res, mapper, 403,
                                ApiResponse.error(CommonErrors.FORBIDDEN, "You do not have permission for this action", null))));
        return http.build();
    }

    private static void write(jakarta.servlet.http.HttpServletResponse res, ObjectMapper mapper, int status,
            ApiResponse<?> body) throws java.io.IOException {
        res.setStatus(status);
        res.setContentType(MediaType.APPLICATION_JSON_VALUE);
        mapper.writeValue(res.getOutputStream(), body);
    }

    private JwtAuthenticationConverter jwtAuthenticationConverter() {
        JwtGrantedAuthoritiesConverter perms = new JwtGrantedAuthoritiesConverter();
        perms.setAuthoritiesClaimName(CurrentUser.CLAIM_PERMISSIONS);
        perms.setAuthorityPrefix("");
        JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(perms);
        return converter;
    }

    @Bean
    SecretKey jwtKey(JwtProperties props) {
        byte[] key = decode(props.secret());
        if (key.length < 32) {
            throw new IllegalStateException("secureedge.security.jwt.secret must be at least 32 bytes");
        }
        return new SecretKeySpec(key, "HmacSHA256");
    }

    @Bean
    JwtEncoder jwtEncoder(SecretKey key) {
        return new NimbusJwtEncoder(new ImmutableSecret<>(key));
    }

    @Bean
    JwtDecoder jwtDecoder(SecretKey key, JwtProperties props, SessionService sessions) {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withSecretKey(key).macAlgorithm(MacAlgorithm.HS256).build();
        // task 42: a token is only good while its login session is active (not logged out, evicted or idle too long)
        OAuth2TokenValidator<Jwt> sessionActive = jwt -> {
            Number sid = jwt.getClaim(CurrentUser.CLAIM_SESSION_ID);
            Number uid = jwt.getClaim(CurrentUser.CLAIM_USER_ID);
            if (sid == null || uid == null || !sessions.validateAndTouch(sid.longValue(), uid.longValue(), jwt.getSubject())) {
                return OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token", "Session ended or expired", null));
            }
            return OAuth2TokenValidatorResult.success();
        };
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(JwtValidators.createDefaultWithIssuer(props.issuer()),
                sessionActive));
        return decoder;
    }

    @Bean
    CorsConfigurationSource corsConfigurationSource(
            @Value("${secureedge.security.cors.allowed-origins:}") List<String> origins) {
        CorsConfiguration cfg = new CorsConfiguration();
        cfg.setAllowedOrigins(origins);
        cfg.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        cfg.setAllowedHeaders(List.of("Authorization", "Content-Type", "X-Trace-Id", "Idempotency-Key"));
        cfg.setExposedHeaders(List.of("X-Trace-Id"));
        cfg.setMaxAge(3600L);
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/api/**", cfg);
        return source;
    }

    private static byte[] decode(String secret) {
        try {
            return Base64.getDecoder().decode(secret);
        } catch (IllegalArgumentException notBase64) {
            return secret.getBytes(StandardCharsets.UTF_8);
        }
    }
}
