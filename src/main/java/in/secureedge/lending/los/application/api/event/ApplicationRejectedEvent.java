package in.secureedge.lending.los.application.api.event;

/**
 * Published when an application is rejected. The notification module (next phase) listens to send
 * the rejection communication to the customer (Blueprint 4.4, Fair Practices Code).
 */
public record ApplicationRejectedEvent(Long applicationId, String applicationNo, String reasonCode, String stage,
        Long rejectedBy) {
}
