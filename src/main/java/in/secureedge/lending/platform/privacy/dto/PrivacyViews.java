package in.secureedge.lending.platform.privacy.dto;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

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

    public record Breach(Long id, String breachNo, String title, String description, String nature, String dataCategories,
            String location, Instant occurredFrom, Instant occurredTo, Instant discoveredAt, Instant reportDueAt,
            Integer estimatedAffected, String likelyImpact, String mitigation, String contactPerson, String status,
            Instant boardIntimatedAt, String boardIntimationRef, Long boardReportDocId, Instant boardReportedAt,
            String boardReportRef, Instant customersNotifiedAt, int customersNotified, int customersToContact, Long createdBy,
            Long closedBy, Instant closedAt, String closureNotes) {
    }

    /** One log table: rows, oldest entry, rows older than a year (kept, as the Rules require at least a year). */
    public record LogTable(String table, String description, long rows, Instant oldest, long olderThanOneYear) {
    }

    /** Retention of one module for a customer: kept until (null = holds nothing; MAX = while business is open). */
    public record Retention(String holder, Instant retainUntil) {
    }

    public record RetentionView(Long customerId, boolean erased, boolean eligible, Instant eligibleFrom,
            List<Retention> holders) {
    }
}
