package in.secureedge.lending.platform.notification.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import in.secureedge.lending.platform.integration.api.SmsPort;
import in.secureedge.lending.platform.integration.api.SmsPort.Delivery;
import in.secureedge.lending.platform.integration.api.SmsPort.DeliveryReport;
import in.secureedge.lending.platform.integration.api.EmailPort;
import in.secureedge.lending.support.PostgresIntegrationTest;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * Delivery reports end up on the notification row and on the journey message; credits below the threshold send one
 * ops e-mail a day. The gateway is a Mockito stand-in.
 */
@TestPropertySource(properties = {"secureedge.scheduling.enabled=false", "secureedge.alerts.emails=ops@example.com",
        "secureedge.alerts.sms-mobiles=", "secureedge.integration.sms.low-balance-alert=500"})
class SmsDeliveryTrackerIntegrationTest extends PostgresIntegrationTest {

    @MockitoBean
    SmsPort sms;

    @MockitoBean
    EmailPort email;

    @Autowired
    SmsDeliveryTracker tracker;

    @Autowired
    JdbcTemplate jdbc;

    private final Instant now = Instant.now();

    @BeforeEach
    void clean() {
        jdbc.update("delete from ntf_notification where reference_id like 'DLRTEST-%'");
        jdbc.update("delete from com_message where dedupe_key like 'DLRTEST-%'");
        reset(sms, email);
    }

    private long notification(String providerRef, Instant sentAt) {
        return jdbc.queryForObject("""
                insert into ntf_notification (channel, template_code, recipient, payload, status, provider_ref, reference_id, sent_at)
                values ('SMS', 'EMI_MISSED', 'XXXXXX3210', 'text', 'SENT', ?, ?, ?) returning id""", Long.class,
                providerRef, "DLRTEST-" + providerRef, Timestamp.from(sentAt));
    }

    private void journeyMessage(String providerRef) {
        jdbc.update("""
                insert into com_message (customer_id, dedupe_key, channel, template_code, category, send_on, send_from, send_to,
                                         expires_on, status, provider_ref, sent_at)
                values (999001, ?, 'SMS', 'EMI_MISSED', 'RECOVERY', current_date, '09:00', '19:00', current_date + 1, 'SENT', ?, now())""",
                "DLRTEST-" + providerRef, providerRef);
    }

    private String delivery(long id) {
        return jdbc.queryForObject("select delivery_status from ntf_notification where id = ?", String.class, id);
    }

    private String messageStatus(String providerRef) {
        return jdbc.queryForObject("select status from com_message where provider_ref = ?", String.class, providerRef);
    }

    @Test
    void reportsReachNotificationAndJourneyMessage() {
        when(sms.tracksDelivery()).thenReturn(true);
        long delivered = notification("P-DEL", now.minus(10, ChronoUnit.MINUTES));
        long failed = notification("P-FAIL", now.minus(20, ChronoUnit.MINUTES));
        long pending = notification("P-PEND", now.minus(30, ChronoUnit.MINUTES));
        long tooNew = notification("P-NEW", now);
        long stale = notification("P-OLD", now.minus(3, ChronoUnit.DAYS));
        journeyMessage("P-DEL");
        journeyMessage("P-FAIL");
        when(sms.deliveryStatus(eq("P-DEL"), any())).thenReturn(new DeliveryReport(Delivery.DELIVERED, "DELIVRD"));
        when(sms.deliveryStatus(eq("P-FAIL"), any())).thenReturn(new DeliveryReport(Delivery.FAILED, "UNDELIV"));
        when(sms.deliveryStatus(eq("P-PEND"), any())).thenReturn(new DeliveryReport(Delivery.PENDING, "Submitted"));

        assertThat(tracker.pollDeliveries()).isGreaterThanOrEqualTo(2);

        assertThat(delivery(delivered)).isEqualTo("DELIVERED");
        assertThat(jdbc.queryForObject("select delivered_at is not null from ntf_notification where id = ?", Boolean.class,
                delivered)).isTrue();
        assertThat(delivery(failed)).isEqualTo("FAILED");
        assertThat(delivery(pending)).isEqualTo("PENDING");
        assertThat(delivery(tooNew)).isNull();
        assertThat(delivery(stale)).isEqualTo("UNKNOWN");
        assertThat(messageStatus("P-DEL")).isEqualTo("DELIVERED");
        assertThat(messageStatus("P-FAIL")).isEqualTo("FAILED");
        verify(sms, never()).deliveryStatus(eq("P-NEW"), any());
        verify(sms, never()).deliveryStatus(eq("P-OLD"), any());

        // final states are not asked again; pending ones are
        tracker.pollDeliveries();
        verify(sms, times(1)).deliveryStatus(eq("P-DEL"), any());
        verify(sms, times(2)).deliveryStatus(eq("P-PEND"), any());
    }

    @Test
    void mockGatewayIsNotPolled() {
        when(sms.tracksDelivery()).thenReturn(false);
        long id = notification("P-MOCK", now.minus(10, ChronoUnit.MINUTES));

        assertThat(tracker.pollDeliveries()).isZero();
        assertThat(delivery(id)).isNull();
        verify(sms, never()).deliveryStatus(anyString(), any());
    }

    @Test
    void lowCreditsAlertOpsOncePerDay() {
        when(sms.balance()).thenReturn(120.0);

        assertThat(tracker.checkBalance()).isEqualTo(120.0);
        tracker.checkBalance();

        verify(email, times(1)).send(eq("ops@example.com"), contains("SMS credits low"), contains("120"), anyString());
    }

    @Test
    void enoughCreditsOrUnknownSendNothing() {
        when(sms.balance()).thenReturn(5000.0);
        tracker.checkBalance();
        when(sms.balance()).thenReturn(null);
        assertThat(tracker.checkBalance()).isNull();

        verify(email, never()).send(anyString(), anyString(), anyString(), anyString());
    }
}
