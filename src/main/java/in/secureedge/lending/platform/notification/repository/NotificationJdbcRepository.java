package in.secureedge.lending.platform.notification.repository;

import java.sql.Timestamp;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * SQL moved unchanged out of NotificationService: same statements, same parameters, same results.
 */
@Repository
@RequiredArgsConstructor
public class NotificationJdbcRepository {

    private final JdbcTemplate jdbc;

    public int upsertSmsQueue(String mobileEnc, String templateCode, String params, String sensitiveKeys, String referenceId) {
        return jdbc.update("""
                insert into ntf_sms_queue (mobile_enc, template_code, params, sensitive_keys, reference_id, status, queued_at)
                values (?, ?, ?::jsonb, ?, ?, 'QUEUED', now()) on conflict (reference_id) do nothing""", mobileEnc, templateCode, params, sensitiveKeys,
                        referenceId);
    }

    public List<Map<String, Object>> lockQueuedSms() {
        return jdbc.queryForList("""
                select id, mobile_enc, template_code, params::text as params, sensitive_keys, reference_id, attempts
                from ntf_sms_queue where status = 'QUEUED' order by id limit 500 for update skip locked""");
    }

    public int markSmsQueueSent(Long id) {
        return jdbc.update("update ntf_sms_queue set status = 'SENT', sent_at = now(), attempts = attempts + 1 where id = ?", id);
    }

    public int updateSmsStatus(String status, int attempts, String lastError, Long id) {
        return jdbc.update("update ntf_sms_queue set status = ?, attempts = ?, last_error = ? where id = ?", status, attempts, lastError, id);
    }

    // ------------------------------------------------------------------ SMS delivery reports

    /** Sent SMS whose delivery is not final yet, sent between {@code from} and {@code to}. */
    public List<Map<String, Object>> findSmsAwaitingDelivery(Timestamp from, Timestamp to, int limit) {
        return jdbc.queryForList("""
                select id, provider_ref, reference_id from ntf_notification
                where channel = 'SMS' and status = 'SENT' and provider_ref is not null
                  and (delivery_status is null or delivery_status = 'PENDING')
                  and sent_at >= ? and sent_at < ?
                order by sent_at limit ?""", from, to, limit);
    }

    public int updateSmsDelivery(Long id, String deliveryStatus, String detail, Timestamp deliveredAt, Timestamp checkedAt) {
        return jdbc.update("""
                update ntf_notification set delivery_status = coalesce(?, delivery_status), delivery_detail = coalesce(?, delivery_detail),
                       delivered_at = coalesce(?, delivered_at), delivery_checked_at = ?
                where id = ?""", deliveryStatus, detail, deliveredAt, checkedAt, id);
    }

    /** SMS still without a final report after the tracking window: given up as UNKNOWN. */
    public int closeStaleSmsDelivery(Timestamp sentBefore) {
        return jdbc.update("""
                update ntf_notification set delivery_status = 'UNKNOWN'
                where channel = 'SMS' and status = 'SENT' and (delivery_status is null or delivery_status = 'PENDING')
                  and sent_at < ?""", sentBefore);
    }
}
