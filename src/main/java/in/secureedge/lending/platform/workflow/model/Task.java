package in.secureedge.lending.platform.workflow.model;

import in.secureedge.lending.platform.common.model.AuditableEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.Getter;

/** Work item (wf_task) - Blueprint 8.1. */
@Getter
@Entity
@Table(name = "wf_task")
public class Task extends AuditableEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "entity_type", nullable = false)
    private String entityType;

    @Column(name = "entity_id", nullable = false)
    private Long entityId;

    private String reference;

    @Column(nullable = false)
    private String stage;

    @Column(name = "assigned_role", nullable = false)
    private String assignedRole;

    @Column(name = "assigned_branch_type")
    private String assignedBranchType;

    @Column(name = "branch_id", nullable = false)
    private Long branchId;

    @Column(name = "assigned_user")
    private Long assignedUser;

    @Column(nullable = false)
    private String status;

    @Column(name = "due_at")
    private Instant dueAt;

    private String action;

    @Column(name = "closed_by")
    private Long closedBy;

    @Column(name = "closed_at")
    private Instant closedAt;

    private String remarks;

    @Column(name = "claimed_at")
    private Instant claimedAt;

    protected Task() {
    }

    @SuppressWarnings("checkstyle:ParameterNumber")
    public Task(String entityType, Long entityId, String reference, String stage, String role, String branchType,
            Long branchId, Instant dueAt, String remarks) {
        this.entityType = entityType;
        this.entityId = entityId;
        this.reference = reference;
        this.stage = stage;
        this.assignedRole = role;
        this.assignedBranchType = branchType;
        this.branchId = branchId;
        this.dueAt = dueAt;
        this.remarks = remarks;
        this.status = "OPEN";
    }

    public void close(String action, Long userId, Instant now) {
        this.status = "DONE";
        this.action = action;
        this.closedBy = userId;
        this.closedAt = now;
    }
}
