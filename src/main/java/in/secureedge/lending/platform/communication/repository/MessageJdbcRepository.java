package in.secureedge.lending.platform.communication.repository;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.stereotype.Repository;

/**
 * SQL moved unchanged out of CommunicationRules, MessageDispatcher: same statements, same parameters, same results.
 */
@Repository
@RequiredArgsConstructor
public class MessageJdbcRepository {

    private final JdbcTemplate jdbc;

    public <T> T findPreferenceByCustomerId(ResultSetExtractor<T> extractor, Long customerId) {
        return jdbc.query("""
                select language, whatsapp_opt_in, wa_session_until, voice_bot_opt_out, email_opt_out, ai_consent, push_token_enc
                from com_preference where customer_id = ?""", extractor, customerId);
    }

    public int ensurePreference(Long customerId) {
        return jdbc.update("insert into com_preference (customer_id) values (?) on conflict do nothing", customerId);
    }

    public String findActivePauseReason(Long loanId, LocalDate pausedUntil) {
        return jdbc.query("""
                select reason from com_pause where loan_account_id = ? and status = 'ACTIVE'
                and (paused_until is null or paused_until >= ?) order by id desc limit 1""", rs -> rs.next() ? rs.getString(1) : null, loanId, pausedUntil);
    }

    public int[] findFrequencyCapByChannel(String channel) {
        return jdbc.query("select per_day, per_week from com_frequency_cap where channel = ?",
                rs -> rs.next() ? new int[] {rs.getInt(1), rs.getInt(2)} : null, channel);
    }

    public Map<String, Object> countRecentMessages(Timestamp sentAt, Long customerId, String channel, Timestamp sentAt2) {
        return jdbc.queryForMap("""
                select count(*) filter (where sent_at >= ?) as day, count(*) as week from com_message
                where customer_id = ? and channel = ? and category <> 'TRANSACTIONAL' and sent_at >= ?
                and status in ('SENT','DELIVERED','READ','REPLIED')""", sentAt, customerId, channel, sentAt2);
    }

    public <T> T findApprovedTemplate(ResultSetExtractor<T> extractor, String code, String channel, String lang) {
        return jdbc.query("""
                    select subject, body, provider_template_id, approved from com_template
                    where code = ? and channel = ? and language = ? and approved""", extractor, code, channel, lang);
    }

    public <T> T findApprovedScript(ResultSetExtractor<T> extractor, String code, String lang) {
        return jdbc.query("""
                    select id, version, purpose, body from com_script where code = ? and language = ? and status = 'APPROVED'""", extractor, code, lang);
    }

    public List<Long> findDueMessageIds(LocalDate sendOn, int value) {
        return jdbc.queryForList("""
                select id from com_message where status = 'QUEUED' and send_on <= ? order by id limit ?""", Long.class, sendOn, value);
    }

    public List<Long> findDueMessageIdsForLoan(Long loanId, LocalDate sendOn) {
        return jdbc.queryForList("""
                select id from com_message where status = 'QUEUED' and loan_account_id = ? and send_on <= ? order by id""", Long.class, loanId, sendOn);
    }

    public <T> T lockQueuedMessage(ResultSetExtractor<T> extractor, Long id) {
        return jdbc.query("""
                select id, loan_account_id, customer_id, step_id, dedupe_key, channel, template_code, category, mandatory, language,
                  params::text as params, attachment_doc_ids, send_on, send_from, send_to, expires_on, attempts
                from com_message where id = ? and status = 'QUEUED' for update skip locked""", extractor, id);
    }

    public int updateMessageRetry(int attempts, String status, String statusReason, Long id) {
        return jdbc.update("update com_message set attempts = ?, status = ?, status_reason = ? where id = ?", attempts, status, statusReason, id);
    }

    public int markMessageSentToTelecaller(Timestamp sentAt, String statusReason, Object id) {
        return jdbc.update("update com_message set status = 'SENT', sent_at = ?, attempts = attempts + 1, status_reason = ?, "
                    + "dest_masked = 'TELECALLER' where id = ?", sentAt, statusReason, id);
    }

    public int insertCall(Long loanId, Long customerId, Object messageId, String scriptCode, int scriptVersion, String callId, Timestamp startAt,
            LocalDate retainUntil) {
        return jdbc.update("""
                insert into com_call (loan_account_id, customer_id, message_id, agent_type, script_code, script_version,
                  provider_call_id, status, start_at, retain_until) values (?, ?, ?, 'AI', ?, ?, ?, 'PLACED', ?, ?)""", loanId, customerId, messageId,
                          scriptCode, scriptVersion, callId, startAt, retainUntil);
    }

    public int markMessageSentToTelecallerWithContent(Timestamp sentAt, String reason, Object id) {
        return jdbc.update("update com_message set status = 'SENT', sent_at = ?, attempts = attempts + 1, dest_masked = 'TELECALLER', "
                + "content_masked = ? where id = ?", sentAt, reason, id);
    }

    public int markMessageSent(Timestamp sentAt, String providerRef, String destMasked, String destHash, String contentMasked, String language, Object id) {
        return jdbc.update("""
                update com_message set status = 'SENT', sent_at = ?, attempts = attempts + 1, provider_ref = ?, dest_masked = ?,
                  dest_hash = ?, content_masked = ?, language = coalesce(?, language), status_reason = null where id = ?""", sentAt, providerRef, destMasked,
                          destHash, contentMasked, language, id);
    }

    public String[] findFallback(Object id) {
        return jdbc.query("select fallback_channel, fallback_template from com_journey_step where id = ?",
                rs -> rs.next() && rs.getString(1) != null ? new String[] {rs.getString(1), rs.getString(2)} : null, id);
    }

    public Long upsertMessage(Object value, Object value2, String value3, Object id) {
        return jdbc.query("""
                insert into com_message (loan_account_id, customer_id, step_id, dedupe_key, channel, template_code, category, mandatory,
                  language, params, attachment_doc_ids, send_on, send_from, send_to, expires_on, status, status_reason)
                select loan_account_id, customer_id, step_id, dedupe_key || '/FB', ?, ?, category, mandatory, language, params,
                  attachment_doc_ids, send_on, send_from, send_to, expires_on, 'QUEUED', ?
                from com_message where id = ? on conflict (dedupe_key) do nothing returning id""", rs -> rs.next() ? rs.getLong(1) : null, value, value2,
                        value3, id);
    }

    public int updateMessageStatus(String status, String reason, Long id) {
        return jdbc.update("update com_message set status = ?, status_reason = ? where id = ?", status, reason, id);
    }

    public int insertPaymentLink(String linkId, Object loanAccountId, String loanNo, BigDecimal amount, String url, LocalDate expires) {
        return jdbc.update("""
                insert into com_payment_link (link_id, loan_account_id, loan_no, amount, url, status, expires_on)
                values (?, ?, ?, ?, ?, 'ACTIVE', ?)""", linkId, loanAccountId, loanNo, amount, url, expires);
    }
}
