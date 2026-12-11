package in.secureedge.lending.platform.security.service;

import in.secureedge.lending.platform.audit.api.AuditApi;
import in.secureedge.lending.platform.audit.api.AuditApi.LoginEvent;
import in.secureedge.lending.platform.common.exception.BusinessException;
import in.secureedge.lending.platform.common.security.CurrentUser;
import in.secureedge.lending.platform.security.config.SessionProperties;
import in.secureedge.lending.platform.security.model.UserSession;
import in.secureedge.lending.platform.security.repository.RefreshTokenRepository;
import in.secureedge.lending.platform.security.repository.UserSessionRepository;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Staff sessions (task 42): the concurrent-login limit at login and the idle timeout on every request. A session ends by logout,
 * by being evicted when the limit is reached, by being idle too long, by a password change, or when a rotated refresh token is
 * replayed. Ending a session also revokes its refresh tokens.
 */
@Service
@RequiredArgsConstructor
@EnableConfigurationProperties(SessionProperties.class)
public class SessionService {

    private static final int LOCK_CLASS = 4201;

    private final UserSessionRepository sessions;
    private final RefreshTokenRepository refreshTokens;
    private final AuditApi audit;
    private final SessionProperties props;
    private final EntityManager em;

    /** Starts a session for a login. At the limit the oldest session(s) are ended, or the login is refused ({@code on-limit=reject}). */
    @Transactional
    public Long open(Long userId, String username) {
        // two logins of the same user at the same moment must not both slip under the limit
        em.createNativeQuery("select count(*) from (select pg_advisory_xact_lock(" + LOCK_CLASS + ", cast(:k as int))) t")
                .setParameter("k", userId.intValue()).getSingleResult();
        Instant now = Instant.now();
        if (props.maxConcurrent() > 0) {
            List<UserSession> active = sessions.findActive(userId, now.minus(props.idleTimeout()));
            int excess = active.size() - props.maxConcurrent() + 1;
            if (excess > 0) {
                if (props.rejectOnLimit()) {
                    throw new BusinessException("SEC-104", "You are already logged in on the maximum number of devices ("
                            + props.maxConcurrent() + "). Log out from another device first.", HttpStatus.CONFLICT);
                }
                for (UserSession old : active.subList(0, excess)) {
                    end(old, now, "EVICTED");
                    audit.recordLogin(userId, username, LoginEvent.SESSION_EVICTED, "session " + old.getId());
                }
            }
        }
        return sessions.save(new UserSession(userId, CurrentUser.clientIp().orElse(null),
                CurrentUser.userAgent().orElse(null), now)).getId();
    }

    /**
     * Called for every authenticated request (and refresh): true if the session is active; it then counts as activity. A session idle
     * for longer than the timeout is ended here (once, with a SESSION_TIMEOUT audit line) and the request is refused.
     */
    @Transactional
    public boolean validateAndTouch(Long sessionId, Long userId, String username) {
        UserSession s = sessions.findById(sessionId).orElse(null);
        if (s == null || !s.getUserId().equals(userId) || s.isRevoked()) {
            return false;
        }
        Instant now = Instant.now();
        if (s.getLastActivityAt().plus(props.idleTimeout()).isBefore(now)) {
            end(s, now, "IDLE");
            audit.recordLogin(userId, username, LoginEvent.SESSION_TIMEOUT, "session " + sessionId);
            return false;
        }
        if (s.getLastActivityAt().plus(props.touchInterval()).isBefore(now)) {
            s.touch(now);
        }
        return true;
    }

    /** True while the session exists and has not been ended (idle time is not looked at). */
    @Transactional(readOnly = true)
    public boolean isLive(Long sessionId) {
        return sessions.findById(sessionId).map(s -> !s.isRevoked()).orElse(false);
    }

    /**
     * Ends one session (logout, replayed refresh token); a session of another user is left alone. Own transaction: on a replayed
     * refresh token the caller throws right after, and the revocation must not roll back with it.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void revoke(Long sessionId, Long userId, String reason) {
        sessions.findById(sessionId).filter(s -> s.getUserId().equals(userId)).ifPresent(s -> end(s, Instant.now(), reason));
    }

    /**
     * Ends every session of the user (password change, refresh-token replay, logout without a session). Runs in its own transaction:
     * on a replayed refresh token the caller throws right after, and the revocation must not roll back with it.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void revokeAllForUser(Long userId, String reason) {
        Instant now = Instant.now();
        sessions.revokeAllForUser(userId, now, reason);
        refreshTokens.revokeAllForUser(userId, now);
    }

    private void end(UserSession s, Instant now, String reason) {
        s.revoke(now, reason);
        refreshTokens.revokeAllForSession(s.getId(), now);
    }
}
