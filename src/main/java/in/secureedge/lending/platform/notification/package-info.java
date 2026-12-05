/**
 * Notifications (Blueprint 7.1 platform/notification, ntf_notification): renders approved templates
 * (templates/notifications/sms_en.properties) and sends through integration ports. Stored payloads
 * never contain OTPs or full PII. Async/outbox delivery for non-OTP messages comes with the outbox.
 */
@ApplicationModule(displayName = "Notification")
package in.secureedge.lending.platform.notification;

import org.springframework.modulith.ApplicationModule;
