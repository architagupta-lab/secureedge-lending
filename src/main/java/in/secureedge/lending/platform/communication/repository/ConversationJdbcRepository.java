package in.secureedge.lending.platform.communication.repository;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * SQL moved unchanged out of ConversationService, CustomerActions, ScriptService: same statements, same parameters, same results.
 */
@Repository
@RequiredArgsConstructor
public class ConversationJdbcRepository {

    private final JdbcTemplate jdbc;

    public int markMessageDeliveredByProviderRef(Timestamp deliveredAt, String providerRef) {
        return jdbc.update("""
                    update com_message set status = 'DELIVERED', delivered_at = ? where provider_ref = ? and status = 'SENT'""", deliveredAt, providerRef);
    }

    public int markMessageReadByProviderRef(Timestamp readAt, Timestamp now, String providerRef) {
        return jdbc.update("""
                    update com_message set status = 'READ', read_at = ?, delivered_at = coalesce(delivered_at, ?)
                    where provider_ref = ? and status in ('SENT','DELIVERED')""", readAt, now, providerRef);
    }

    public int markMessageFailedByProviderRef(String providerRef) {
        return jdbc.update("""
                    update com_message set status = 'FAILED', status_reason = 'PROVIDER_REPORTED_FAILURE'
                    where provider_ref = ? and status in ('SENT','DELIVERED')""", providerRef);
    }

    public Long countConversationsByProviderRef(String providerRef) {
        return jdbc.queryForObject("select count(*) from com_conversation where provider_ref = ?", Long.class, providerRef);
    }

    public Map<String,Object> findLastMessageToDestination(String destHash) {
        return jdbc.query("""
                select id, customer_id, loan_account_id, params::text as params from com_message
                where dest_hash = ? and sent_at is not null order by id desc limit 1""", rs -> rs.next()
                ? Map.<String, Object>of("id", rs.getLong(1), "customer", rs.getLong(2), "loan",
                        rs.getObject(3) == null ? 0L : rs.getLong(3), "params", rs.getString(4)) : null, destHash);
    }

    public int updateWhatsAppSession(Timestamp waSessionUntil, Long customerId) {
        return jdbc.update("update com_preference set wa_session_until = ? where customer_id = ?", waSessionUntil, customerId);
    }

    public int markMessageReplied(String reply, Object id) {
        return jdbc.update("update com_message set status = 'REPLIED', reply = ? where id = ?", reply, id);
    }

    public int insertPaymentLink(String linkId, Long loanId, String loanNo, BigDecimal amount, String url, LocalDate expires) {
        return jdbc.update("""
                insert into com_payment_link (link_id, loan_account_id, loan_no, amount, url, status, expires_on)
                values (?, ?, ?, ?, ?, 'ACTIVE', ?)""", linkId, loanId, loanNo, amount, url, expires);
    }

    public int updateConversationProviderRef(String ref, Long id) {
        return jdbc.update("update com_conversation set provider_ref = ? where id = ?", ref, id);
    }

    public Long insertConversation(Long customerId, Long loanId, String dir, String textMasked, String intent, String handledBy, Long inference,
            String providerRef, Timestamp at) {
        return jdbc.queryForObject("""
                insert into com_conversation (customer_id, loan_account_id, channel, direction, text_masked, intent, handled_by,
                  ai_inference_id, provider_ref, at) values (?, ?, 'WHATSAPP', ?, ?, ?, ?, ?, ?, ?) returning id""", Long.class, customerId, loanId, dir,
                          textMasked, intent, handledBy, inference, providerRef, at);
    }

    public Map<String,Object> lockCallByProviderCallId(String providerCallId) {
        return jdbc.query("""
                select id, loan_account_id, customer_id, message_id, status, start_at from com_call where provider_call_id = ? for update""",
                        rs -> rs.next() ? Map.<String, Object>of("id", rs.getLong(1), "loan", rs.getLong(2), "customer", rs.getLong(3),
                        "message", rs.getLong(4), "status", rs.getString(5), "start", rs.getTimestamp(6)) : null, providerCallId);
    }

    public int updateCallResult(String status, Timestamp endAt, String outcome, LocalDate ptpDate, BigDecimal ptpAmount, String recordingKey,
            String transcriptKey, String sentiment, String complianceFlags, Long callId) {
        return jdbc.update("""
                update com_call set status = ?, end_at = ?, outcome = ?, ptp_date = ?, ptp_amount = ?, recording_key = ?,
                  transcript_key = ?, sentiment = ?, compliance_flags = ? where id = ?""", status, endAt, outcome, ptpDate, ptpAmount, recordingKey,
                          transcriptKey, sentiment, complianceFlags, callId);
    }

    public int updateMessageDeliveryStatus(String status, Timestamp deliveredAt, Object id) {
        return jdbc.update("update com_message set status = ?, delivered_at = ? where id = ? and status = 'SENT'", status, deliveredAt, id);
    }

    public int updateLanguage(String language, Long customerId) {
        return jdbc.update("update com_preference set language = ? where customer_id = ?", language, customerId);
    }

    public int updateWhatsAppOptIn(Boolean whatsappOptIn, Timestamp whatsappOptInAt, String optInSource, Long customerId) {
        return jdbc.update("""
                    update com_preference set whatsapp_opt_in = ?, whatsapp_opt_in_at = ?, whatsapp_opt_in_source = ?
                    where customer_id = ?""", whatsappOptIn, whatsappOptInAt, optInSource, customerId);
    }

    public int updateVoiceBotOptOut(Boolean voiceBotOptOut, Long customerId) {
        return jdbc.update("update com_preference set voice_bot_opt_out = ? where customer_id = ?", voiceBotOptOut, customerId);
    }

    public int updateEmailOptOut(Boolean emailOptOut, Long customerId) {
        return jdbc.update("update com_preference set email_opt_out = ? where customer_id = ?", emailOptOut, customerId);
    }

    public int updateAiConsent(Boolean aiConsent, Timestamp aiConsentAt, Long customerId) {
        return jdbc.update("update com_preference set ai_consent = ?, ai_consent_at = ? where customer_id = ?", aiConsent, aiConsentAt, customerId);
    }

    public int updatePushToken(String pushTokenEnc, Long customerId) {
        return jdbc.update("update com_preference set push_token_enc = ? where customer_id = ?", pushTokenEnc, customerId);
    }

    public int touchPreference(Long userId, Timestamp updatedAt, Long customerId) {
        return jdbc.update("update com_preference set updated_by = ?, updated_at = ? where customer_id = ?", userId, updatedAt, customerId);
    }

    public Long findActivePauseId(Long loanId, String reason) {
        return jdbc.query("""
                select id from com_pause where loan_account_id = ? and status = 'ACTIVE' and reason = ? limit 1""", rs -> rs.next() ? rs.getLong(1) : null,
                        loanId, reason);
    }

    public Long insertPause(Long loanId, String reason, String remarks, Timestamp pausedAt, LocalDate until, Long userId) {
        return jdbc.queryForObject("""
                    insert into com_pause (loan_account_id, reason, remarks, status, paused_at, paused_until, raised_by)
                    values (?, ?, ?, 'ACTIVE', ?, ?, ?) returning id""", Long.class, loanId, reason, remarks, pausedAt, until, userId);
    }

    public Map<String, Object> getPauseById(Long id) {
        return jdbc.queryForMap("select * from com_pause where id = ?", id);
    }

    public int resolvePause(Long userId, Timestamp resolvedAt, String resolution, Long pauseId, Long loanId) {
        return jdbc.update("""
                update com_pause set status = 'RESOLVED', resolved_by = ?, resolved_at = ?, resolution = ?
                where id = ? and loan_account_id = ? and status = 'ACTIVE'""", userId, resolvedAt, resolution, pauseId, loanId);
    }

    public List<Map<String, Object>> findScripts() {
        return jdbc.queryForList("""
                select id, code, version, language, purpose, body, status, maker_id, checker_id, created_at, approved_at
                from com_script order by code, language, version desc""");
    }

    public Integer nextScriptVersion(String code, String language) {
        return jdbc.queryForObject("select coalesce(max(version), 0) + 1 from com_script where code = ? and language = ?", Integer.class, code, language);
    }

    public Long insertScript(String code, Integer version, String language, String purpose, String body, Long makerId, Timestamp createdAt) {
        return jdbc.queryForObject("""
                insert into com_script (code, version, language, purpose, body, status, maker_id, created_at)
                values (?, ?, ?, ?, ?, 'PENDING', ?, ?) returning id""", Long.class, code, version, language, purpose, body, makerId, createdAt);
    }

    public int markScriptRetiredByCodeAndLanguage(Object code, Object language) {
        return jdbc.update("update com_script set status = 'RETIRED' where code = ? and language = ? and status = 'APPROVED'", code, language);
    }

    public int markScriptApproved(Long checkerId, Timestamp approvedAt, Long id) {
        return jdbc.update("update com_script set status = 'APPROVED', checker_id = ?, approved_at = ? where id = ?", checkerId, approvedAt, id);
    }

    public int markScriptRetired(Long checkerId, Long id) {
        return jdbc.update("update com_script set status = 'RETIRED', checker_id = ? where id = ?", checkerId, id);
    }

    public List<Map<String, Object>> findScriptById(Long id) {
        return jdbc.queryForList("""
                select id, code, version, language, purpose, body, status, maker_id, checker_id, created_at, approved_at
                from com_script where id = ?""", id);
    }
}
