package in.secureedge.lending.los.sanction.model;

import in.secureedge.lending.platform.common.model.AuditableEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.Getter;

/** Condition attached to a sanction (los_sanction_condition); cleared in pre-disbursal (stage 7). */
@Getter
@Entity
@Table(name = "los_sanction_condition")
public class SanctionCondition extends AuditableEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "sanction_id")
    private Sanction sanction;

    @Column(name = "condition_text", nullable = false)
    private String conditionText;

    @Column(nullable = false)
    private String type;

    @Column(nullable = false)
    private String status;

    @Column(name = "cleared_by")
    private Long clearedBy;

    @Column(name = "cleared_at")
    private Instant clearedAt;

    @Column(name = "clear_remarks")
    private String clearRemarks;

    public void clear(Long userId, String remarks, Instant now) {
        if (!"OPEN".equals(status)) {
            throw new in.secureedge.lending.platform.common.exception.BusinessException("SAN-110", "Condition already " + status);
        }
        this.status = "CLEARED";
        this.clearedBy = userId;
        this.clearedAt = now;
        this.clearRemarks = remarks;
    }

    protected SanctionCondition() {
    }

    SanctionCondition(Sanction sanction, String text, String type) {
        this.sanction = sanction;
        this.conditionText = text;
        this.type = type;
        this.status = "OPEN";
    }
}
