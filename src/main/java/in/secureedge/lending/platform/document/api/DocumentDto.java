package in.secureedge.lending.platform.document.api;

import java.time.Instant;

/** status: UPLOADED (clean, awaiting review), VERIFIED, REJECTED. */
public record DocumentDto(Long id, String ownerType, Long ownerId, Long partyId, String docType, String fileName,
        String contentType, long sizeBytes, String sha256, String status, Long uploadedBy, Instant uploadedAt,
        Long reviewedBy, Instant reviewedAt, String reviewRemarks, String scanEngine) {
}
