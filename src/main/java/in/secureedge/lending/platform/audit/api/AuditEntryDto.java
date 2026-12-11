package in.secureedge.lending.platform.audit.api;

import java.time.Instant;

/** Read model of one audit row. old/new values are JSON strings. */
public record AuditEntryDto(Long id, String entityType, Long entityId, String action, String oldValue,
        String newValue, Long userId, String username, String role, String ip, String traceId, Instant at) {
}
