package in.secureedge.lending.platform.security.service;

import in.secureedge.lending.platform.security.config.JwtProperties;

import in.secureedge.lending.platform.common.security.CurrentUser;
import in.secureedge.lending.platform.common.exception.BusinessException;
import in.secureedge.lending.platform.security.model.RefreshToken;
import in.secureedge.lending.platform.security.repository.RefreshTokenRepository;
import in.secureedge.lending.platform.user.api.AuthenticatedUser;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Issues access tokens (JWT, HS256) and opaque refresh tokens. Refresh tokens are stored only as a
 * SHA-256 hash and rotated on every use; re-use of a rotated token revokes the whole family.
 */
@Service
@RequiredArgsConstructor
public class TokenService {

    private final JwtEncoder encoder;
    private final JwtProperties props;
    private final RefreshTokenRepository refreshTokens;
    private final SessionService sessions;
    private final SecureRandom random = new SecureRandom();

    public record TokenPair(String accessToken, long expiresInSeconds, String refreshToken) {
        @Override
        public String toString() {
            return "TokenPair[redacted]";
        }
    }

    /** The user and login session a refresh token belongs to. */
    public record Consumed(Long userId, Long sessionId) {
    }

    @Transactional
    public TokenPair issue(AuthenticatedUser user, Long sessionId) {
        return new TokenPair(accessToken(user, sessionId), props.accessTokenTtl().toSeconds(),
                newRefreshToken(user.id(), sessionId));
    }

    /** Validates and rotates a refresh token. Returns the user and session the token belongs to. */
    @Transactional
    public Consumed consumeRefreshToken(String raw) {
        RefreshToken token = refreshTokens.findByTokenHash(sha256(raw))
                .orElseThrow(SecurityErrors::invalidRefresh);
        Instant now = Instant.now();
        if (token.isRevoked()) {
            // A rotated token was presented again while its session is still live: assume theft and end that session.
            // (A token revoked because its session ended - logout, eviction, idle - is just refused.)
            if (token.getSessionId() != null && sessions.isLive(token.getSessionId())) {
                sessions.revoke(token.getSessionId(), token.getUserId(), "REUSE");
            }
            throw SecurityErrors.invalidRefresh();
        }
        if (token.isExpired(now)) {
            throw SecurityErrors.invalidRefresh();
        }
        token.revoke(now);
        return new Consumed(token.getUserId(), token.getSessionId());
    }

    @Transactional
    public TokenPair rotate(AuthenticatedUser user, Long sessionId) {
        return issue(user, sessionId);
    }

    private String accessToken(AuthenticatedUser user, Long sessionId) {
        Instant now = Instant.now();
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer(props.issuer())
                .subject(user.username())
                .issuedAt(now)
                .expiresAt(now.plus(props.accessTokenTtl()))
                .claim(CurrentUser.CLAIM_USER_ID, user.id())
                .claim(CurrentUser.CLAIM_SESSION_ID, sessionId)
                .claim(CurrentUser.CLAIM_BRANCH_ID, user.branchId())
                .claim(CurrentUser.CLAIM_ROLES, List.copyOf(user.roles()))
                // A user who must change password gets no business permissions until they do.
                .claim(CurrentUser.CLAIM_PERMISSIONS, user.mustChangePassword() ? List.of() : List.copyOf(user.permissions()))
                .claim("pwdChange", user.mustChangePassword())
                .build();
        JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).build();
        return encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
    }

    private String newRefreshToken(Long userId, Long sessionId) {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String raw = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        refreshTokens.save(new RefreshToken(userId, sha256(raw), Instant.now().plus(props.refreshTokenTtl()), sessionId));
        return raw;
    }

    static String sha256(String raw) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(raw.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    static final class SecurityErrors {
        private SecurityErrors() {
        }

        static BusinessException invalidRefresh() {
            return new BusinessException("SEC-102", "Session expired. Please log in again.", HttpStatus.UNAUTHORIZED);
        }
    }
}
