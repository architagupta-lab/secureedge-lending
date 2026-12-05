package in.secureedge.lending.platform.communication.conversation;

import in.secureedge.lending.platform.audit.api.AuditApi;
import in.secureedge.lending.platform.common.util.PiiCrypto;
import in.secureedge.lending.platform.common.exception.BusinessException;
import in.secureedge.lending.platform.common.exception.NotFoundException;
import in.secureedge.lending.platform.communication.api.CollectionDisputeRaised;
import in.secureedge.lending.platform.communication.api.CommunicationApi.PreferenceChange;
import in.secureedge.lending.platform.communication.channel.CommunicationRules;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * What a customer (or staff on their behalf) can change at any time (Blueprint 16.5): WhatsApp opt-in / out, "stop
 * calls", e-mail unsubscribe, AI consent (DPDP), language, and pausing automated collection on a dispute / complaint /
 * request for a person. Every change is audited; the caller owns the transaction.
 */
@Component
public class CustomerActions {

    private static final Set<String> PAUSE_REASONS = Set.of("DISPUTE", "COMPLAINT", "HUMAN_REQUESTED", "OTHER");
    private static final Set<String> LANGUAGES = Set.of("en", "hi", "bn", "mr", "ta", "te", "kn", "ml", "gu", "pa", "or", "as");

    private final JdbcTemplate jdbc;
    private final CommunicationRules rules;
    private final PiiCrypto crypto;
    private final AuditApi audit;
    private final ApplicationEventPublisher events;

    public CustomerActions(JdbcTemplate jdbc, CommunicationRules rules, PiiCrypto crypto, AuditApi audit,
            ApplicationEventPublisher events) {
        this.jdbc = jdbc;
        this.rules = rules;
        this.crypto = crypto;
        this.audit = audit;
        this.events = events;
    }

    public Map<String, Object> updatePreferences(Long customerId, PreferenceChange c, Long userId) {
        rules.ensurePreference(customerId);
        var before = rules.preference(customerId);
        Timestamp now = Timestamp.from(rules.now());
        if (c.language() != null) {
            if (!LANGUAGES.contains(c.language())) {
                throw new BusinessException("COM-100", "Unsupported language " + c.language());
            }
            jdbc.update("update com_preference set language = ? where customer_id = ?", c.language(), customerId);
        }
        if (c.whatsappOptIn() != null) {
            if (c.whatsappOptIn() && (c.optInSource() == null || c.optInSource().isBlank())) {
                throw new BusinessException("COM-108", "WhatsApp opt-in needs its source (branch form, app, WhatsApp reply...)");
            }
            jdbc.update("""
                    update com_preference set whatsapp_opt_in = ?, whatsapp_opt_in_at = ?, whatsapp_opt_in_source = ?
                    where customer_id = ?""", c.whatsappOptIn(), now, c.optInSource(), customerId);
        }
        if (c.voiceBotOptOut() != null) {
            jdbc.update("update com_preference set voice_bot_opt_out = ? where customer_id = ?", c.voiceBotOptOut(), customerId);
        }
        if (c.emailOptOut() != null) {
            jdbc.update("update com_preference set email_opt_out = ? where customer_id = ?", c.emailOptOut(), customerId);
        }
        if (c.aiConsent() != null) {
            jdbc.update("update com_preference set ai_consent = ?, ai_consent_at = ? where customer_id = ?", c.aiConsent(), now,
                    customerId);
        }
        if (c.pushToken() != null) {
            jdbc.update("update com_preference set push_token_enc = ? where customer_id = ?",
                    c.pushToken().isBlank() ? null : crypto.encrypt(c.pushToken()), customerId);
        }
        jdbc.update("update com_preference set updated_by = ?, updated_at = ? where customer_id = ?", userId, now, customerId);
        var after = rules.preference(customerId);
        audit.record("COM_PREFERENCE", customerId, "UPDATE", view(before), view(after));
        return view(after);
    }

    public static Map<String, Object> view(CommunicationRules.Preference p) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("language", p.language());
        m.put("whatsappOptIn", p.whatsappOptIn());
        m.put("voiceBotOptOut", p.voiceBotOptOut());
        m.put("emailOptOut", p.emailOptOut());
        m.put("aiConsent", p.aiConsent());
        m.put("pushRegistered", p.pushTokenEnc() != null);
        m.put("whatsappSessionUntil", p.waSessionUntil());
        return m;
    }

    /** Pauses automated reminders / recovery messages and bot calls for the loan (transactional messages continue). */
    public Map<String, Object> pause(Long loanId, String reason, String remarks, LocalDate until, Long userId) {
        if (!PAUSE_REASONS.contains(reason)) {
            throw new BusinessException("COM-100", "Pause reason must be one of " + PAUSE_REASONS);
        }
        Long existing = jdbc.query("""
                select id from com_pause where loan_account_id = ? and status = 'ACTIVE' and reason = ? limit 1""",
                rs -> rs.next() ? rs.getLong(1) : null, loanId, reason);
        Long id = existing;
        if (id == null) {
            id = jdbc.queryForObject("""
                    insert into com_pause (loan_account_id, reason, remarks, status, paused_at, paused_until, raised_by)
                    values (?, ?, ?, 'ACTIVE', ?, ?, ?) returning id""", Long.class, loanId, reason, remarks,
                    Timestamp.from(rules.now()), until, userId);
            audit.record("COM_PAUSE", id, "PAUSED", null, Map.of("loanId", loanId, "reason", reason,
                    "until", String.valueOf(until)));
            if (Set.of("DISPUTE", "COMPLAINT").contains(reason)) {
                events.publishEvent(new CollectionDisputeRaised(loanId, id, reason, remarks));
            }
        }
        return jdbc.queryForMap("select * from com_pause where id = ?", id);
    }

    public void resume(Long loanId, Long pauseId, String resolution, Long userId) {
        int n = jdbc.update("""
                update com_pause set status = 'RESOLVED', resolved_by = ?, resolved_at = ?, resolution = ?
                where id = ? and loan_account_id = ? and status = 'ACTIVE'""", userId, Timestamp.from(rules.now()), resolution,
                pauseId, loanId);
        if (n == 0) {
            throw new NotFoundException("COM-404", "No active pause " + pauseId + " on this loan");
        }
        audit.record("COM_PAUSE", pauseId, "RESOLVED", null, Map.of("resolution", resolution));
    }
}
