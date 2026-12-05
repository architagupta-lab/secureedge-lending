package in.secureedge.lending.los.credit.model;

import in.secureedge.lending.platform.common.model.AuditableEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.Getter;

/**
 * Customer consent for a data-processing purpose (DPDP Act; Blueprint 11 "block bureau pull without
 * consent"). Recorded here until the SecureEdge DPDP consent platform API is integrated.
 */
@Getter
@Entity
@Table(name = "los_consent")
public class Consent extends AuditableEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "application_id", nullable = false)
    private Long applicationId;

    @Column(name = "applicant_id", nullable = false)
    private Long applicantId;

    @Column(nullable = false)
    private String purpose;

    @Column(nullable = false)
    private String mode;

    private String reference;

    @Column(name = "captured_by")
    private Long capturedBy;

    @Column(name = "captured_at", nullable = false)
    private Instant capturedAt;

    protected Consent() {
    }

    public Consent(Long applicationId, Long applicantId, String purpose, String mode, String reference, Long capturedBy,
            Instant capturedAt) {
        this.applicationId = applicationId;
        this.applicantId = applicantId;
        this.purpose = purpose;
        this.mode = mode;
        this.reference = reference;
        this.capturedBy = capturedBy;
        this.capturedAt = capturedAt;
    }
}
