package in.secureedge.lending.los.documentation.model;

import in.secureedge.lending.platform.common.exception.BusinessException;
import in.secureedge.lending.platform.common.model.AuditableEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import lombok.Builder;
import lombok.Getter;

/**
 * Key Fact Statement for one sanction (los_kfs) with the generated documents, the figures shown to the
 * customer, and acceptance evidence (time, IP, device) required by RBI KFS / Digital Lending directions.
 */
@Getter
@Entity
@Table(name = "los_kfs")
public class Kfs extends AuditableEntity {

    public enum Status { GENERATED, ACCEPTED, SUPERSEDED }

    private static final int MAX_OTP_ATTEMPTS = 5;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "application_id", nullable = false)
    private Long applicationId;

    @Column(name = "sanction_id", nullable = false)
    private Long sanctionId;

    @Column(name = "kfs_doc_id", nullable = false)
    private Long kfsDocId;

    @Column(name = "sanction_letter_doc_id", nullable = false)
    private Long sanctionLetterDocId;

    @Column(name = "agreement_doc_id", nullable = false)
    private Long agreementDocId;

    @Column(nullable = false)
    private BigDecimal apr;

    @Column(name = "net_disbursed", nullable = false)
    private BigDecimal netDisbursed;

    @Column(name = "total_interest", nullable = false)
    private BigDecimal totalInterest;

    @Column(name = "total_payable", nullable = false)
    private BigDecimal totalPayable;

    @Column(nullable = false)
    private String language;

    /** Task 36: demand promissory note, signed with the agreement in one eSign pack. */
    @Column(name = "dp_note_doc_id")
    private Long dpNoteDocId;

    /** Task 36: the product's schedule of charges handed over with the KFS. */
    @Column(name = "charges_doc_id")
    private Long chargesDocId;

    /** Task 36: KFS in the customer's language (Hindi); the English KFS stays the master copy. */
    @Column(name = "kfs_local_doc_id")
    private Long kfsLocalDocId;

    @jakarta.persistence.Enumerated(jakarta.persistence.EnumType.STRING)
    @Column(nullable = false)
    private Status status;

    @Column(name = "shown_at")
    private Instant shownAt;

    @Column(name = "otp_hash")
    private String otpHash;

    @Column(name = "otp_expires_at")
    private Instant otpExpiresAt;

    @Column(name = "otp_attempts", nullable = false)
    private int otpAttempts;

    @Column(name = "accepted_at")
    private Instant acceptedAt;

    @Column(name = "accept_ip")
    private String acceptIp;

    @Column(name = "accept_device")
    private String acceptDevice;

    protected Kfs() {
    }

    @Builder
    @SuppressWarnings("checkstyle:ParameterNumber")
    Kfs(Long applicationId, Long sanctionId, Long kfsDocId, Long sanctionLetterDocId, Long agreementDocId,
            BigDecimal apr, BigDecimal netDisbursed, BigDecimal totalInterest, BigDecimal totalPayable, String language,
            Long dpNoteDocId, Long chargesDocId, Long kfsLocalDocId) {
        this.applicationId = applicationId;
        this.sanctionId = sanctionId;
        this.kfsDocId = kfsDocId;
        this.sanctionLetterDocId = sanctionLetterDocId;
        this.agreementDocId = agreementDocId;
        this.apr = apr;
        this.netDisbursed = netDisbursed;
        this.totalInterest = totalInterest;
        this.totalPayable = totalPayable;
        this.language = language;
        this.dpNoteDocId = dpNoteDocId;
        this.chargesDocId = chargesDocId;
        this.kfsLocalDocId = kfsLocalDocId;
        this.status = Status.GENERATED;
    }

    public void markShown(Instant now) {
        if (shownAt == null) {
            shownAt = now;
        }
    }

    public void issueOtp(String hash, Instant expiresAt) {
        requireGenerated();
        if (shownAt == null) {
            throw new BusinessException("DOCN-102", "Show the KFS to the customer before asking for acceptance");
        }
        this.otpHash = hash;
        this.otpExpiresAt = expiresAt;
        this.otpAttempts = 0;
    }

    /** @return true when accepted; false on a wrong OTP (attempt counted) */
    public boolean accept(String hash, Instant now, String ip, String device) {
        requireGenerated();
        if (otpHash == null || otpExpiresAt.isBefore(now)) {
            throw new BusinessException("DOCN-103", "OTP expired or not requested - send a new OTP");
        }
        if (otpAttempts >= MAX_OTP_ATTEMPTS) {
            throw new BusinessException("DOCN-104", "Too many wrong OTPs - send a new OTP");
        }
        if (!java.security.MessageDigest.isEqual(otpHash.getBytes(java.nio.charset.StandardCharsets.UTF_8),
                hash.getBytes(java.nio.charset.StandardCharsets.UTF_8))) {
            otpAttempts++;
            return false;
        }
        this.status = Status.ACCEPTED;
        this.acceptedAt = now;
        this.acceptIp = ip;
        this.acceptDevice = device;
        this.otpHash = null;
        return true;
    }

    public void supersede() {
        if (status == Status.GENERATED) {
            status = Status.SUPERSEDED;
        }
    }

    private void requireGenerated() {
        if (status != Status.GENERATED) {
            throw new BusinessException("DOCN-101", "This KFS is " + status.name().toLowerCase());
        }
    }
}
