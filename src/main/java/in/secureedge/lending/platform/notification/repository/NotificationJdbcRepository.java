package in.secureedge.lending.platform.notification.repository;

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
}
