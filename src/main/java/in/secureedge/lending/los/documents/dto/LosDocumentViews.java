package in.secureedge.lending.los.documents.dto;

import java.time.Instant;
import java.util.List;

public final class LosDocumentViews {

    private LosDocumentViews() {
    }

    public record Summary(Long applicationId, String applicationStatus, List<ApplicantDocs> applicants,
            boolean allMandatoryVerified, Actions actions) {
    }

    public record ApplicantDocs(Long applicantId, String name, String role, List<Item> items) {
    }

    /** state: MISSING, PENDING_REVIEW, VERIFIED, REJECTED (from the best document of this type). */
    public record Item(String docType, String label, boolean mandatory, boolean inChecklist, String state,
            List<Doc> documents) {
    }

    public record Doc(Long id, String fileName, String contentType, long sizeBytes, String status, Long uploadedBy,
            String uploadedByName, Instant uploadedAt, Long reviewedBy, String reviewedByName, Instant reviewedAt,
            String reviewRemarks, boolean reviewable) {
    }

    public record Actions(boolean canUpload, boolean canReview, boolean canComplete) {
    }
}
