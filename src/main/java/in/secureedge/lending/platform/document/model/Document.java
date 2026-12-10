package in.secureedge.lending.platform.document.model;

import in.secureedge.lending.platform.common.exception.AccessDeniedBusinessException;
import in.secureedge.lending.platform.common.exception.BusinessException;
import in.secureedge.lending.platform.common.model.AuditableEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import lombok.Getter;

/** Document metadata (doc_document). Content lives in storage under {@code storageKey}. Never deleted. */
@Getter
@Entity
@Table(name = "doc_document")
public class Document extends AuditableEntity {

    public enum Status { UPLOADED, VERIFIED, REJECTED, ERASED }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "owner_type", nullable = false, updatable = false)
    private String ownerType;

    @Column(name = "owner_id", nullable = false, updatable = false)
    private Long ownerId;

    @Column(name = "party_id", updatable = false)
    private Long partyId;

    @Column(name = "doc_type", nullable = false, updatable = false)
    private String docType;

    @Column(name = "file_name", nullable = false, updatable = false)
    private String fileName;

    @Column(name = "content_type", nullable = false, updatable = false)
    private String contentType;

    @Column(name = "size_bytes", nullable = false, updatable = false)
    private long sizeBytes;

    @Column(name = "storage_key", nullable = false, updatable = false)
    private String storageKey;

    @Column(nullable = false, updatable = false)
    private String sha256;

    @Column(name = "scan_engine", nullable = false, updatable = false)
    private String scanEngine;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status;

    @Column(name = "uploaded_by", updatable = false)
    private Long uploadedBy;

    @Column(name = "reviewed_by")
    private Long reviewedBy;

    @Column(name = "reviewed_at")
    private Instant reviewedAt;

    @Column(name = "review_remarks")
    private String reviewRemarks;

    protected Document() {
    }

    @SuppressWarnings("checkstyle:ParameterNumber")
    public Document(String ownerType, Long ownerId, Long partyId, String docType, String fileName, String contentType,
            long sizeBytes, String storageKey, String sha256, String scanEngine, Long uploadedBy) {
        this.ownerType = ownerType;
        this.ownerId = ownerId;
        this.partyId = partyId;
        this.docType = docType;
        this.fileName = fileName;
        this.contentType = contentType;
        this.sizeBytes = sizeBytes;
        this.storageKey = storageKey;
        this.sha256 = sha256;
        this.scanEngine = scanEngine;
        this.uploadedBy = uploadedBy;
        this.status = Status.UPLOADED;
    }

    /** System-generated or trusted-integration documents need no human review. */
    public void markSystemVerified(Instant now) {
        this.status = Status.VERIFIED;
        this.reviewedAt = now;
        this.reviewRemarks = "System generated";
    }

    /** DPDP erasure after retention: the file is gone; the row stays (type, dates, hash) for the record. */
    public void markErased(Instant now) {
        this.status = Status.ERASED;
        this.fileName = "erased";
        this.reviewedAt = now;
        this.reviewRemarks = "Erased after the retention period (DPDP)";
    }

    /** Maker-checker: whoever uploaded a document cannot verify or reject it. */
    public void review(Status decision, Long reviewer, String remarks, Instant now) {
        if (status != Status.UPLOADED) {
            throw new BusinessException("DOC-106", "Document has already been " + status.name().toLowerCase());
        }
        if (Objects.equals(uploadedBy, reviewer)) {
            throw new AccessDeniedBusinessException("DOC-105",
                    "Maker-checker: you uploaded this document, another officer must review it");
        }
        this.status = decision;
        this.reviewedBy = reviewer;
        this.reviewedAt = now;
        this.reviewRemarks = remarks;
    }
}
