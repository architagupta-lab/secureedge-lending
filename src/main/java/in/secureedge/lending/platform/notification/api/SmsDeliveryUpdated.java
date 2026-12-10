package in.secureedge.lending.platform.notification.api;

import java.time.Instant;

/**
 * The gateway reported a final delivery state for a sent SMS.
 *
 * @param providerRef the gateway message id (as stored with the message)
 * @param delivered   true = delivered to the handset, false = failed (undelivered, DND, rejected, expired)
 * @param detail      the gateway's own status text
 */
public record SmsDeliveryUpdated(String providerRef, boolean delivered, String detail, Instant at) {
}
