package in.secureedge.lending.los.documentation.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

public final class DocumentationViews {

    private DocumentationViews() {
    }

    public record Summary(Long applicationId, String applicationStatus, KfsView kfs, EsignView esign, MandateView mandate,
            List<Doc> documents, int coolingOffDays, Actions actions) {
    }

    public record KfsView(Long id, String status, BigDecimal apr, BigDecimal netDisbursed, BigDecimal totalInterest,
            BigDecimal totalPayable, Instant shownAt, Instant acceptedAt, String acceptIp, String acceptDevice,
            Long kfsDocId, Long sanctionLetterDocId, Long agreementDocId, String language, Long kfsLocalDocId,
            Long dpNoteDocId, Long chargesDocId) {
    }

    public record EsignView(String txnId, String status, Instant expiresAt, Long signedDocumentId, Instant completedAt) {
    }

    public record MandateView(String type, String umrn, String accountMasked, String ifsc, BigDecimal maxAmount,
            String status, String message) {
    }

    public record Doc(Long id, String docType, String fileName, String sha256, Instant at) {
    }

    public record Actions(boolean canAcceptKfs, boolean canEsign, boolean canRegisterMandate, boolean canGenerate) {
    }
}
