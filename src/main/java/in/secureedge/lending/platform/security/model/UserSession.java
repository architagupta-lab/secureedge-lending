package in.secureedge.lending.platform.security.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.Getter;

/** One login (sec_session): the access token carries its id, a request is only valid while the session is active. */
@Getter
@Entity
@Table(name = "sec_session")
public class UserSession {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "last_activity_at", nullable = false)
    private Instant lastActivityAt;

    @Column(name = "revoked_at")
    private Instant revokedAt;

    @Column(name = "revoke_reason", length = 20)
    private String revokeReason;

    @Column(length = 64)
    private String ip;

    @Column(length = 255)
    private String device;

    protected UserSession() {
    }

    public UserSession(Long userId, String ip, String device, Instant now) {
        this.userId = userId;
        this.ip = ip;
        this.device = device == null || device.length() <= 255 ? device : device.substring(0, 255);
        this.createdAt = now;
        this.lastActivityAt = now;
    }

    public boolean isRevoked() {
        return revokedAt != null;
    }

    public void revoke(Instant now, String reason) {
        if (revokedAt == null) {
            this.revokedAt = now;
            this.revokeReason = reason;
        }
    }

    public void touch(Instant now) {
        this.lastActivityAt = now;
    }
}
