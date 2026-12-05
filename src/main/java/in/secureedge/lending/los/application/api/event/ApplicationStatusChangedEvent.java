package in.secureedge.lending.los.application.api.event;

import java.time.Instant;

/** Published for every status transition (TAT reporting, notifications). */
public record ApplicationStatusChangedEvent(Long applicationId, String fromStatus, String toStatus, String action,
        Long userId, Instant at) {
}
