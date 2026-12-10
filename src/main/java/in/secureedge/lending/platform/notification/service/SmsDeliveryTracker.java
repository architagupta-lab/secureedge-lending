package in.secureedge.lending.platform.notification.service;

import in.secureedge.lending.platform.integration.api.SmsPort;
import in.secureedge.lending.platform.integration.api.SmsPort.Delivery;
import in.secureedge.lending.platform.integration.api.SmsPort.DeliveryReport;
import in.secureedge.lending.platform.notification.api.NotificationApi;
import in.secureedge.lending.platform.notification.api.SmsDeliveryUpdated;
import in.secureedge.lending.platform.notification.repository.NotificationJdbcRepository;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * Follows up sent SMS with the gateway:
 * <ul>
 *   <li><b>Delivery reports</b> - every 30 minutes, SMS sent in the last 48 hours without a final state are asked
 *       for their status (msg24x7 MessageStatus). DELIVERED / FAILED are written on the notification row and
 *       published as {@link SmsDeliveryUpdated} (the communication module updates its journey message). After
 *       48 hours without a final report the row is closed as UNKNOWN.</li>
 *   <li><b>Credits</b> - every hour the gateway balance is read; below the threshold an ops alert (e-mail) is
 *       sent, at most once a day.</li>
 * </ul>
 * Nothing runs with the mock gateway ({@link SmsPort#tracksDelivery()} false, no balance).
 */
@Service
class SmsDeliveryTracker {

    private static final Logger log = LoggerFactory.getLogger(SmsDeliveryTracker.class);
    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private static final Duration WINDOW = Duration.ofHours(48);
    /** Reports are not asked for SMS younger than this (the operator needs a moment). */
    private static final Duration SETTLE = Duration.ofMinutes(2);
    private static final int BATCH = 200;

    private final SmsPort sms;
    private final NotificationJdbcRepository repository;
    private final NotificationApi notifications;
    private final ApplicationEventPublisher events;
    private final Clock clock;
    private final long lowBalance;
    private volatile LocalDate lowBalanceAlerted;

    SmsDeliveryTracker(SmsPort sms, NotificationJdbcRepository repository, NotificationApi notifications,
            ApplicationEventPublisher events, Clock clock,
            @Value("${secureedge.integration.sms.low-balance-alert:1000}") long lowBalance) {
        this.sms = sms;
        this.repository = repository;
        this.notifications = notifications;
        this.events = events;
        this.clock = clock;
        this.lowBalance = lowBalance;
    }

    // ------------------------------------------------------------------ delivery reports

    @Scheduled(cron = "${secureedge.integration.sms.delivery-cron:0 */30 * * * *}", zone = "Asia/Kolkata")
    void scheduledDeliveryPoll() {
        try {
            pollDeliveries();
        } catch (RuntimeException e) {
            log.error("SMS delivery poll failed", e);
        }
    }

    /** @return number of SMS that reached a final state (DELIVERED / FAILED) in this run */
    int pollDeliveries() {
        if (!sms.tracksDelivery()) {
            return 0;
        }
        Instant now = clock.instant();
        repository.closeStaleSmsDelivery(Timestamp.from(now.minus(WINDOW)));
        int finished = 0;
        for (Map<String, Object> row : repository.findSmsAwaitingDelivery(Timestamp.from(now.minus(WINDOW)),
                Timestamp.from(now.minus(SETTLE)), BATCH)) {
            Long id = ((Number) row.get("id")).longValue();
            String ref = (String) row.get("provider_ref");
            DeliveryReport r = sms.deliveryStatus(ref, (String) row.get("reference_id"));
            Timestamp checked = Timestamp.from(now);
            switch (r.status()) {
                case DELIVERED, FAILED -> {
                    repository.updateSmsDelivery(id, r.status().name(), r.detail(),
                            r.status() == Delivery.DELIVERED ? checked : null, checked);
                    events.publishEvent(new SmsDeliveryUpdated(ref, r.status() == Delivery.DELIVERED, r.detail(), now));
                    finished++;
                }
                case PENDING -> repository.updateSmsDelivery(id, "PENDING", r.detail(), null, checked);
                default -> repository.updateSmsDelivery(id, null, null, null, checked);
            }
        }
        return finished;
    }

    // ------------------------------------------------------------------ credits

    @Scheduled(cron = "${secureedge.integration.sms.balance-cron:0 5 * * * *}", zone = "Asia/Kolkata")
    void scheduledBalanceCheck() {
        try {
            checkBalance();
        } catch (RuntimeException e) {
            log.error("SMS balance check failed", e);
        }
    }

    /** @return the credits left, or null when the gateway does not report them */
    Double checkBalance() {
        Double credits = sms.balance();
        if (credits == null) {
            return null;
        }
        LocalDate today = clock.instant().atZone(IST).toLocalDate();
        if (credits < lowBalance && !today.equals(lowBalanceAlerted)) {
            lowBalanceAlerted = today;
            notifications.alertOps("SMS credits low",
                    "msg24x7 has " + Math.round(credits) + " SMS credits left (alert below " + lowBalance
                            + "). Recharge to keep OTP and reminder SMS going.");
        }
        return credits;
    }
}
