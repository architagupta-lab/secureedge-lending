package in.secureedge.lending.platform.workflow.api;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;

/** A configuration change request. {@code status}: PENDING, APPROVED, REJECTED (by a checker) or CANCELLED (by the maker). */
public record ConfigChangeDto(Long id, String configType, String configKey, ConfigChangeAction action, JsonNode payload,
        String reason, String status, Long requestedBy, String requestedByName, Instant requestedAt, Long decidedBy,
        String decidedByName, Instant decidedAt, String decisionRemarks) {
}
