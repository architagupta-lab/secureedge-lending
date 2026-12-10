package in.secureedge.lending.platform.privacy.dto;

import java.time.Instant;
import java.time.LocalDate;

/** Rows of the privacy tables as returned by the API. */
public final class PrivacyViews {

    private PrivacyViews() {
    }

    public record Purpose(String code, String description, boolean withdrawable) {
    }

    public record Notice(Long id, int version, String language, String title, String body, boolean placeholder,
            LocalDate effectiveFrom) {
    }

    public record NoticeAck(Long id, Long customerId, int noticeVersion, String language, String mode, String reference,
            Long applicationId, Long capturedBy, Instant acknowledgedAt) {
    }

    public record Consent(Long id, Long customerId, String purpose, String status, String mode, String reference,
            Integer noticeVersion, Long applicationId, String source, Instant givenAt, Long givenBy, Instant withdrawnAt,
            Long withdrawnBy, String withdrawReason) {
    }

    public record Request(Long id, String requestNo, Long customerId, String type, String channel, String details, String status,
            Instant receivedAt, Instant dueAt, Long createdBy, Long summaryDocId, String resolution, Long decidedBy,
            Instant decidedAt) {
    }
}
