package in.secureedge.lending.platform.audit.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.Builder;
import lombok.Getter;

/** Login / logout / failed-login trail (aud_login_log). Append-only. */
@Getter
@Entity
@Table(name = "aud_login_log")
public class LoginLog {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "aud_login_log_seq")
    @SequenceGenerator(name = "aud_login_log_seq", sequenceName = "aud_login_log_seq", allocationSize = 50)
    private Long id;

    @Column(name = "user_id")
    private Long userId;

    private String username;

    @Column(nullable = false)
    private String event;

    private String detail;
    private String ip;
    private String device;

    @Column(nullable = false)
    private Instant at;

    protected LoginLog() {
    }

    @Builder
    LoginLog(Long userId, String username, String event, String detail, String ip, String device, Instant at) {
        this.userId = userId;
        this.username = username;
        this.event = event;
        this.detail = detail;
        this.ip = ip;
        this.device = device;
        this.at = at;
    }
}
