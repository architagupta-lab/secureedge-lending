package in.secureedge.lending.platform.communication.conversation;

import in.secureedge.lending.platform.communication.repository.ConversationJdbcRepository;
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

    private final ConversationJdbcRepository conversationJdbcRepository;
    private final CommunicationRules rules;
    private final PiiCrypto crypto;
    private final AuditApi audit;
    private final ApplicationEventPublisher events;

    public CustomerActions(ConversationJdbcRepository conversationJdbcRepository, CommunicationRules rules, PiiCrypto crypto, AuditApi audit,
            ApplicationEventPublisher events) {
        this.conversationJdbcRepository = conversationJdbcRepository;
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
            conversationJdbcRepository.updateLanguage(c.language(), customerId);
        }
        if (c.whatsappOptIn() != null) {
            if (c.whatsappOptIn() && (c.optInSource() == null || c.optInSource().isBlank())) {
                throw new BusinessException("COM-108", "WhatsApp opt-in needs its source (branch form, app, WhatsApp reply...)");
            }
            conversationJdbcRepository.updateWhatsAppOptIn(c.whatsappOptIn(), now, c.optInSource(), customerId);
        }
        if (c.voiceBotOptOut() != null) {
            conversationJdbcRepository.updateVoiceBotOptOut(c.voiceBotOptOut(), customerId);
        }
        if (c.emailOptOut() != null) {
            conversationJdbcRepository.updateEmailOptOut(c.emailOptOut(), customerId);
        }
        if (c.aiConsent() != null) {
            conversationJdbcRepository.updateAiConsent(c.aiConsent(), now, customerId);
        }
        if (c.pushToken() != null) {
            conversationJdbcRepository.updatePushToken(c.pushToken().isBlank() ? null : crypto.encrypt(c.pushToken()), customerId);
        }
        conversationJdbcRepository.touchPreference(userId, now, customerId);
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
        Long existing = conversationJdbcRepository.findActivePauseId(loanId, reason);
        Long id = existing;
        if (id == null) {
            id = conversationJdbcRepository.insertPause(loanId, reason, remarks, Timestamp.from(rules.now()), until, userId);
            audit.record("COM_PAUSE", id, "PAUSED", null, Map.of("loanId", loanId, "reason", reason,
                    "until", String.valueOf(until)));
            if (Set.of("DISPUTE", "COMPLAINT").contains(reason)) {
                events.publishEvent(new CollectionDisputeRaised(loanId, id, reason, remarks));
            }
        }
        return conversationJdbcRepository.getPauseById(id);
    }

    public void resume(Long loanId, Long pauseId, String resolution, Long userId) {
        int n = conversationJdbcRepository.resolvePause(userId, Timestamp.from(rules.now()), resolution, pauseId, loanId);
        if (n == 0) {
            throw new NotFoundException("COM-404", "No active pause " + pauseId + " on this loan");
        }
        audit.record("COM_PAUSE", pauseId, "RESOLVED", null, Map.of("resolution", resolution));
    }
}
