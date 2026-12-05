package in.secureedge.lending.los.underwriting.model;

import in.secureedge.lending.platform.common.exception.BusinessException;
import in.secureedge.lending.platform.common.model.AuditableEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.Getter;

/** A failed DEVIATION rule needing approval at its level (los_deviation). */
@Getter
@Entity
@Table(name = "los_deviation")
public class Deviation extends AuditableEntity {

    public enum Status { PENDING, APPROVED, REJECTED, SUPERSEDED }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "application_id", nullable = false)
    private Long applicationId;

    @Column(name = "run_no", nullable = false)
    private int runNo;

    @Column(name = "rule_code", nullable = false)
    private String ruleCode;

    @Column(nullable = false)
    private int level;

    @Column(nullable = false)
    private String description;

    @Column(name = "actual_value")
    private String actualValue;

    private String justification;

    @jakarta.persistence.Enumerated(jakarta.persistence.EnumType.STRING)
    @Column(nullable = false)
    private Status status;

    @Column(name = "decided_by")
    private Long decidedBy;

    @Column(name = "decided_at")
    private Instant decidedAt;

    @Column(name = "decision_remarks")
    private String decisionRemarks;

    protected Deviation() {
    }

    public Deviation(Long applicationId, int runNo, String ruleCode, int level, String description, String actualValue,
            String justification) {
        this.applicationId = applicationId;
        this.runNo = runNo;
        this.ruleCode = ruleCode;
        this.level = level;
        this.description = description;
        this.actualValue = actualValue;
        this.justification = justification;
        this.status = Status.PENDING;
    }

    public void justify(String text) {
        requirePending();
        this.justification = text;
    }

    public void supersede() {
        if (status == Status.PENDING) {
            status = Status.SUPERSEDED;
        }
    }

    public void decide(boolean approve, Long userId, String remarks, Instant now) {
        requirePending();
        this.status = approve ? Status.APPROVED : Status.REJECTED;
        this.decidedBy = userId;
        this.decidedAt = now;
        this.decisionRemarks = remarks;
    }

    private void requirePending() {
        if (status != Status.PENDING) {
            throw new BusinessException("UW-106", "Deviation is already " + status.name().toLowerCase());
        }
    }
}
