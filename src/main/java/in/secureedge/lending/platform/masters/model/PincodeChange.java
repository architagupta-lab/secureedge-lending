package in.secureedge.lending.platform.masters.model;

import in.secureedge.lending.platform.common.exception.AccessDeniedBusinessException;
import in.secureedge.lending.platform.common.exception.BusinessException;
import in.secureedge.lending.platform.common.model.AuditableEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import lombok.Getter;

/**
 * Request to mark or clear a negative-area pincode (mst_pincode_change). Applied only when another admin approves:
 * a negative area turns away every new loan application from that pincode.
 */
@Getter
@Entity
@Table(name = "mst_pincode_change")
public class PincodeChange extends AuditableEntity {

    public enum Status { PENDING, APPROVED, REJECTED }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, updatable = false)
    private String pincode;

    @Column(name = "negative_area", nullable = false, updatable = false)
    private boolean negativeArea;

    @Column(nullable = false, updatable = false)
    private String reason;

    @jakarta.persistence.Enumerated(jakarta.persistence.EnumType.STRING)
    @Column(nullable = false)
    private Status status;

    @Column(name = "requested_by", nullable = false, updatable = false)
    private Long requestedBy;

    @Column(name = "decided_by")
    private Long decidedBy;

    @Column(name = "decided_at")
    private Instant decidedAt;

    @Column(name = "decision_remarks")
    private String decisionRemarks;

    protected PincodeChange() {
    }

    public PincodeChange(String pincode, boolean negativeArea, String reason, Long requestedBy) {
        this.pincode = pincode;
        this.negativeArea = negativeArea;
        this.reason = reason;
        this.requestedBy = requestedBy;
        this.status = Status.PENDING;
    }

    public void decide(boolean approve, Long checker, String remarks, Instant now) {
        if (status != Status.PENDING) {
            throw new BusinessException("PIN-106", "This request is already " + status);
        }
        if (Objects.equals(requestedBy, checker)) {
            throw new AccessDeniedBusinessException("PIN-104", "Maker-checker: the requester cannot approve or reject it");
        }
        this.status = approve ? Status.APPROVED : Status.REJECTED;
        this.decidedBy = checker;
        this.decidedAt = now;
        this.decisionRemarks = remarks;
    }
}
