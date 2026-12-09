package in.secureedge.lending.los.kyc.model;

import in.secureedge.lending.platform.common.model.AuditableEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.Getter;

/** One Aadhaar OTP transaction. Holds the vendor's transaction id - never the Aadhaar number. */
@Getter
@Entity
@Table(name = "los_aadhaar_otp")
public class AadhaarOtpRequest extends AuditableEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "application_id", nullable = false, updatable = false)
    private Long applicationId;

    @Column(name = "applicant_id", nullable = false, updatable = false)
    private Long applicantId;

    @Column(name = "otp_txn_ref", nullable = false, updatable = false)
    private String otpTxnRef;

    /** PENDING, VERIFIED, FAILED, EXPIRED, SUPERSEDED */
    @Column(nullable = false)
    private String status;

    @Column(nullable = false)
    private int attempts;

    @Column(name = "consent_at", nullable = false, updatable = false)
    private Instant consentAt;

    @Column(name = "expires_at", nullable = false, updatable = false)
    private Instant expiresAt;

    protected AadhaarOtpRequest() {
    }

    public AadhaarOtpRequest(Long applicationId, Long applicantId, String otpTxnRef, Instant consentAt, Instant expiresAt) {
        this.applicationId = applicationId;
        this.applicantId = applicantId;
        this.otpTxnRef = otpTxnRef;
        this.consentAt = consentAt;
        this.expiresAt = expiresAt;
        this.status = "PENDING";
    }

    public boolean isPending() {
        return "PENDING".equals(status);
    }

    public boolean isExpired(Instant now) {
        return !now.isBefore(expiresAt);
    }

    /** @return attempts used after this wrong OTP */
    public int wrongOtp() {
        return ++attempts;
    }

    public void mark(String newStatus) {
        this.status = newStatus;
    }
}
