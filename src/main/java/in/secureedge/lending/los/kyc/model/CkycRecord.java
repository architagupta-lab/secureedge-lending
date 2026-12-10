package in.secureedge.lending.los.kyc.model;

import in.secureedge.lending.platform.common.model.AuditableEntity;
import in.secureedge.lending.platform.common.util.EncryptedStringConverter;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.LocalDate;
import lombok.Getter;

/**
 * A CKYC search hit for one applicant and its download (los_ckyc_record, task 40). FOUND after the search, OTP_SENT while
 * the customer's download OTP is pending, DOWNLOADED with the record (encrypted JSON), FAILED after too many wrong OTPs,
 * SUPERSEDED by a newer search.
 */
@Getter
@Entity
@Table(name = "los_ckyc_record")
public class CkycRecord extends AuditableEntity {

    public enum Status { FOUND, OTP_SENT, DOWNLOADED, FAILED, SUPERSEDED }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "application_id", nullable = false, updatable = false)
    private Long applicationId;

    @Column(name = "applicant_id", nullable = false, updatable = false)
    private Long applicantId;

    @Column(name = "customer_id", nullable = false, updatable = false)
    private Long customerId;

    @Column(name = "verification_id", nullable = false, updatable = false)
    private Long verificationId;

    @Column(name = "search_ref", nullable = false, updatable = false)
    private String searchRef;

    @Column(name = "masked_ckyc_no", nullable = false, updatable = false)
    private String maskedCkycNo;

    @jakarta.persistence.Enumerated(jakarta.persistence.EnumType.STRING)
    @Column(nullable = false)
    private Status status;

    @Column(name = "otp_txn_ref")
    private String otpTxnRef;

    @Column(name = "otp_attempts", nullable = false)
    private int otpAttempts;

    @Column(name = "otp_expires_at")
    private Instant otpExpiresAt;

    @Column(name = "consent_at")
    private Instant consentAt;

    @Column(name = "downloaded_at")
    private Instant downloadedAt;

    @Column(name = "kyc_date")
    private LocalDate kycDate;

    /** The downloaded record as JSON - personal data, encrypted at rest. */
    @Convert(converter = EncryptedStringConverter.class)
    @Column(name = "record_json")
    private String recordJson;

    @Column(name = "address_applied_as")
    private String addressAppliedAs;

    protected CkycRecord() {
    }

    public CkycRecord(Long applicationId, Long applicantId, Long customerId, Long verificationId, String searchRef,
            String maskedCkycNo, LocalDate kycDate) {
        this.applicationId = applicationId;
        this.applicantId = applicantId;
        this.customerId = customerId;
        this.verificationId = verificationId;
        this.searchRef = searchRef;
        this.maskedCkycNo = maskedCkycNo;
        this.kycDate = kycDate;
        this.status = Status.FOUND;
    }

    /** The registry sent the download OTP; a new OTP replaces the previous one and resets the attempts. */
    public void otpSent(String txnRef, Instant consent, Instant expiresAt) {
        this.otpTxnRef = txnRef;
        this.consentAt = consent;
        this.otpExpiresAt = expiresAt;
        this.otpAttempts = 0;
        this.status = Status.OTP_SENT;
    }

    public boolean isOtpExpired(Instant now) {
        return otpExpiresAt != null && !now.isBefore(otpExpiresAt);
    }

    /** @return attempts used after this wrong OTP */
    public int wrongOtp() {
        return ++otpAttempts;
    }

    public void downloaded(String json, LocalDate recordKycDate, Instant now) {
        this.recordJson = json;
        this.kycDate = recordKycDate;
        this.downloadedAt = now;
        this.otpTxnRef = null;
        this.status = Status.DOWNLOADED;
    }

    public void addressApplied(String type) {
        this.addressAppliedAs = type;
    }

    public void mark(Status newStatus) {
        this.status = newStatus;
    }
}
