package in.secureedge.lending.los.documentation.model;

import in.secureedge.lending.platform.common.model.AuditableEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.Getter;

/** One eSign transaction for the loan agreement (los_esign). */
@Getter
@Entity
@Table(name = "los_esign")
public class EsignRequest extends AuditableEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "application_id", nullable = false)
    private Long applicationId;

    @Column(name = "kfs_id", nullable = false)
    private Long kfsId;

    @Column(name = "document_id", nullable = false)
    private Long documentId;

    @Column(name = "txn_id", nullable = false, unique = true)
    private String txnId;

    /** INITIATED, SIGNED, FAILED, EXPIRED */
    @Column(nullable = false)
    private String status;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "signed_document_id")
    private Long signedDocumentId;

    @Column(name = "completed_at")
    private Instant completedAt;

    protected EsignRequest() {
    }

    public EsignRequest(Long applicationId, Long kfsId, Long documentId, String txnId, Instant expiresAt) {
        this.applicationId = applicationId;
        this.kfsId = kfsId;
        this.documentId = documentId;
        this.txnId = txnId;
        this.expiresAt = expiresAt;
        this.status = "INITIATED";
    }

    public void signed(Long signedDocId, Instant now) {
        this.status = "SIGNED";
        this.signedDocumentId = signedDocId;
        this.completedAt = now;
    }

    public void ended(String finalStatus, Instant now) {
        this.status = finalStatus;
        this.completedAt = now;
    }
}
