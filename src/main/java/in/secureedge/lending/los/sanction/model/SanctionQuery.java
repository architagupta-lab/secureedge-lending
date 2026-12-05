package in.secureedge.lending.los.sanction.model;

import in.secureedge.lending.platform.common.model.AuditableEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.Getter;

/** SEND_BACK query from the sanctioning authority and its answer (los_query). */
@Getter
@Entity
@Table(name = "los_query")
public class SanctionQuery extends AuditableEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "application_id", nullable = false)
    private Long applicationId;

    @Column(name = "raised_by", nullable = false)
    private Long raisedBy;

    @Column(name = "query_text", nullable = false)
    private String queryText;

    @Column(name = "raised_at", nullable = false)
    private Instant raisedAt;

    private String response;

    @Column(name = "resolved_by")
    private Long resolvedBy;

    @Column(name = "resolved_at")
    private Instant resolvedAt;

    @Column(name = "resolution_target")
    private String resolutionTarget;

    protected SanctionQuery() {
    }

    public SanctionQuery(Long applicationId, Long raisedBy, String text, Instant now) {
        this.applicationId = applicationId;
        this.raisedBy = raisedBy;
        this.queryText = text;
        this.raisedAt = now;
    }

    public void resolve(String response, String target, Long userId, Instant now) {
        this.response = response;
        this.resolutionTarget = target;
        this.resolvedBy = userId;
        this.resolvedAt = now;
    }
}
