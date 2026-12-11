package in.secureedge.lending.platform.security.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.Getter;

/** A login whose password was right and which waits for the SMS OTP (sec_login_challenge). Holds hashes only. */
@Getter
@Entity
@Table(name = "sec_login_challenge")
public class LoginChallenge {

    public enum Status { PENDING, USED, LOCKED }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "token_hash", nullable = false, unique = true, length = 64)
    private String tokenHash;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "otp_hash", nullable = false, length = 64)
    private String otpHash;

    @jakarta.persistence.Enumerated(jakarta.persistence.EnumType.STRING)
    @Column(nullable = false, length = 10)
    private Status status = Status.PENDING;

    @Column(nullable = false)
    private int attempts;

    @Column(nullable = false)
    private int resends;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(length = 64)
    private String ip;

    protected LoginChallenge() {
    }

    public LoginChallenge(Long userId, String tokenHash, String otpHash, Instant expiresAt, String ip, Instant now) {
        this.userId = userId;
        this.tokenHash = tokenHash;
        this.otpHash = otpHash;
        this.expiresAt = expiresAt;
        this.ip = ip;
        this.createdAt = now;
    }

    public boolean isExpired(Instant now) {
        return expiresAt.isBefore(now);
    }

    public void wrongAttempt() {
        attempts++;
    }

    public void lock() {
        status = Status.LOCKED;
    }

    public void use() {
        status = Status.USED;
    }

    /** A new code: the old one stops working, the attempts start again, the clock restarts. */
    public void resend(String newOtpHash, Instant newExpiry) {
        this.otpHash = newOtpHash;
        this.expiresAt = newExpiry;
        this.attempts = 0;
        this.resends++;
    }
}
