package in.secureedge.lending.los.kyc.model;

import in.secureedge.lending.los.kyc.enums.CheckType;
import in.secureedge.lending.los.kyc.enums.KycOutcome;

import in.secureedge.lending.platform.common.util.EncryptedStringConverter;
import in.secureedge.lending.platform.common.exception.BusinessException;
import in.secureedge.lending.platform.common.model.AuditableEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.Getter;

/**
 * One verification attempt (los_kyc_verification). Re-running a check creates a new row; the latest
 * row per (applicant, check type) is the one that counts. Rows are never deleted.
 */
@Getter
@Entity
@Table(name = "los_kyc_verification")
public class KycVerification extends AuditableEntity {

    public enum Decision { ACCEPTED, REJECTED }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "application_id", nullable = false, updatable = false)
    private Long applicationId;

    @Column(name = "applicant_id", nullable = false, updatable = false)
    private Long applicantId;

    @Enumerated(EnumType.STRING)
    @Column(name = "check_type", nullable = false, updatable = false)
    private CheckType checkType;

    /** Provider answer: VERIFIED / NOT_FOUND / INVALID / ERROR. */
    @Column(name = "provider_status", nullable = false, updatable = false)
    private String providerStatus;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false)
    private KycOutcome outcome;

    @Column(name = "match_score", updatable = false)
    private Integer matchScore;

    @Column(name = "name_returned", updatable = false)
    private String nameReturned;

    @Column(name = "message", updatable = false)
    private String message;

    /** Account number for PENNY_DROP (encrypted) + IFSC. */
    @Convert(converter = EncryptedStringConverter.class)
    @Column(name = "account_number", updatable = false)
    private String accountNumber;

    @Column(name = "ifsc", updatable = false)
    private String ifsc;

    @Column(name = "vendor_ref", updatable = false)
    private String vendorRef;

    @Column(name = "int_log_id", updatable = false)
    private Long intLogId;

    @Column(name = "run_by", updatable = false)
    private Long runBy;

    @Enumerated(EnumType.STRING)
    private Decision decision;

    @Column(name = "decided_by")
    private Long decidedBy;

    @Column(name = "decided_at")
    private Instant decidedAt;

    @Column(name = "decision_remarks")
    private String decisionRemarks;

    protected KycVerification() {
    }

    @SuppressWarnings("checkstyle:ParameterNumber")
    public KycVerification(Long applicationId, Long applicantId, CheckType checkType, String providerStatus,
            KycOutcome outcome, Integer matchScore, String nameReturned, String message, String accountNumber,
            String ifsc, String vendorRef, Long intLogId, Long runBy) {
        this.applicationId = applicationId;
        this.applicantId = applicantId;
        this.checkType = checkType;
        this.providerStatus = providerStatus;
        this.outcome = outcome;
        this.matchScore = matchScore;
        this.nameReturned = nameReturned;
        this.message = message;
        this.accountNumber = accountNumber;
        this.ifsc = ifsc;
        this.vendorRef = vendorRef;
        this.intLogId = intLogId;
        this.runBy = runBy;
    }

    /**
     * An officer may override REVIEW results, and FAILED results where the source exists but the name
     * differs (e.g. name change after marriage, with evidence). NOT_FOUND / INVALID cannot be overridden.
     */
    public boolean isOverridable() {
        return decision == null && (outcome == KycOutcome.REVIEW
                || (outcome == KycOutcome.FAILED && "VERIFIED".equals(providerStatus)));
    }

    public boolean isEffectivelyPassed() {
        return decision == Decision.ACCEPTED || (decision == null && outcome == KycOutcome.PASSED);
    }

    public void decide(Decision d, Long userId, String remarks, Instant now) {
        if (!isOverridable()) {
            throw new BusinessException("KYC-103", "This result cannot be overridden; re-run the check instead");
        }
        this.decision = d;
        this.decidedBy = userId;
        this.decidedAt = now;
        this.decisionRemarks = remarks;
    }
}
