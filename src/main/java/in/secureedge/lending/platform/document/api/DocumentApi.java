package in.secureedge.lending.platform.document.api;

import java.util.List;
import java.util.Optional;

public interface DocumentApi {

    /**
     * Validates, scans and stores a file. Throws BusinessException DOC-101..104 for unsupported type,
     * bad size, infected content or scanner unavailable (nothing is stored in those cases).
     */
    DocumentDto store(StoreRequest request);

    /**
     * Renders templates/documents/{template}.html with the model and stores the PDF as a system-generated
     * document (status VERIFIED, no antivirus scan - the content is produced by the application itself).
     */
    DocumentDto generatePdf(String ownerType, Long ownerId, Long partyId, String docType, String template,
            java.util.Map<String, Object> model, String fileName);

    /**
     * Same as {@link #generatePdf(String, Long, Long, String, String, java.util.Map, String)} in a language:
     * {@code en} (searchable text) or {@code hi} (Devanagari drawn as vector outlines - not searchable).
     */
    DocumentDto generatePdf(String ownerType, Long ownerId, Long partyId, String docType, String template,
            java.util.Map<String, Object> model, String fileName, String language);

    /** Stores a PDF received from a trusted integration (e.g. eSign ASP) after type + integrity checks. */
    DocumentDto storeTrusted(String ownerType, Long ownerId, Long partyId, String docType, String fileName,
            byte[] pdf);

    /** System-generated non-PDF file (report CSV): stored encrypted with hash, no antivirus scan, status VERIFIED. */
    DocumentDto storeGeneratedFile(String ownerType, Long ownerId, String docType, String fileName, String contentType,
            byte[] content);

    List<DocumentDto> list(String ownerType, Long ownerId);

    Optional<DocumentDto> find(Long documentId);

    /** Returns decrypted content after verifying its SHA-256; writes a DOWNLOAD audit entry. */
    DocumentContent open(Long documentId);

    /** VERIFIED or REJECTED by a user other than the uploader (DOC-105). */
    DocumentDto review(Long documentId, ReviewDecision decision, Long reviewerId, String remarks);

    /**
     * DPDP erasure: deletes the files of an owner (e.g. one application) for one party, or the owner's system documents
     * when {@code partyId} is null. The rows stay, marked ERASED. @return number of files erased
     */
    int erase(String ownerType, Long ownerId, Long partyId);

    enum ReviewDecision { VERIFIED, REJECTED }

    /** @param partyId optional sub-owner, e.g. the applicant id within an application */
    record StoreRequest(String ownerType, Long ownerId, Long partyId, String docType, String originalFileName,
            byte[] content, Long uploadedBy) {
        @Override
        public String toString() {
            return "StoreRequest[" + ownerType + "/" + ownerId + ", " + docType + "]";
        }
    }

    record DocumentContent(String fileName, String contentType, byte[] content) {
        @Override
        public String toString() {
            return "DocumentContent[" + fileName + "]";
        }
    }
}
