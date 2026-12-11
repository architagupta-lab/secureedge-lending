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
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** Append-only. The DB user has INSERT/SELECT only on this table in UAT/prod (see deploy/sql). */
@Getter
@Entity
@Table(name = "aud_audit_log")
public class AuditLog {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "aud_audit_log_seq")
    @SequenceGenerator(name = "aud_audit_log_seq", sequenceName = "aud_audit_log_seq", allocationSize = 50)
    private Long id;

    @Column(name = "entity_type", nullable = false)
    private String entityType;

    @Column(name = "entity_id")
    private Long entityId;

    @Column(nullable = false)
    private String action;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "old_value", columnDefinition = "jsonb")
    private String oldValue;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "new_value", columnDefinition = "jsonb")
    private String newValue;

    @Column(name = "user_id")
    private Long userId;

    private String username;

    /** Role code(s) of the acting user, comma separated; SYSTEM for jobs and unauthenticated events. */
    @Column(nullable = false)
    private String role;

    private String ip;
    private String device;

    @Column(name = "trace_id")
    private String traceId;

    @Column(nullable = false)
    private Instant at;

    protected AuditLog() {
    }

    @Builder
    AuditLog(String entityType, Long entityId, String action, String oldValue, String newValue, Long userId,
            String username, String role, String ip, String device, String traceId, Instant at) {
        this.entityType = entityType;
        this.entityId = entityId;
        this.action = action;
        this.oldValue = oldValue;
        this.newValue = newValue;
        this.userId = userId;
        this.username = username;
        this.role = role;
        this.ip = ip;
        this.device = device;
        this.traceId = traceId;
        this.at = at;
    }
}
