package in.secureedge.lending.platform.communication.channel;

import in.secureedge.lending.platform.communication.repository.MessageJdbcRepository;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Blueprint 16.5 guardrail data in one place: permitted hours, preferences / consents, pauses, frequency caps,
 * approved templates and scripts, and the texts every recovery / bot message must carry.
 */
@Component
public class CommunicationRules {

    public static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    /** RBI recovery conduct: no calls (bot or human) and no reminders outside 08:00-19:00. Not configurable. */
    public static final LocalTime HARD_FROM = LocalTime.of(8, 0);
    public static final LocalTime HARD_TO = LocalTime.of(19, 0);

    private final MessageJdbcRepository messageJdbcRepository;
    private final Clock clock;

    @Value("${secureedge.bank.name:SecureEdge Demo Bank}")
    private String bankName;

    @Value("${secureedge.bank.grievance-officer:Grievance Redressal Officer}")
    private String grievanceOfficer;

    @Value("${secureedge.bank.grievance-phone:1800-000-0000}")
    private String grievancePhone;

    @Value("${secureedge.bank.grievance-email:grievance@example.com}")
    private String grievanceEmail;

    @Value("${secureedge.communication.voice-disclosure:This is an automated call from {bank} about your loan.}")
    private String disclosure;

    @Value("${secureedge.communication.voice-opt-out:Say AGENT at any time to speak to a bank officer, or STOP CALLS to stop these calls.}")
    private String optOut;

    public CommunicationRules(MessageJdbcRepository messageJdbcRepository, Clock clock) {
        this.messageJdbcRepository = messageJdbcRepository;
        this.clock = clock;
    }

    public record Preference(Long customerId, String language, boolean whatsappOptIn, Instant waSessionUntil,
            boolean voiceBotOptOut, boolean emailOptOut, boolean aiConsent, String pushTokenEnc) {

        public boolean waSessionOpen(Instant now) {
            return waSessionUntil != null && waSessionUntil.isAfter(now);
        }
    }

    public record Template(String code, String channel, String language, String subject, String body,
            String providerTemplateId, boolean approved) {
    }

    public record Script(Long id, String code, int version, String language, String purpose, String body) {
    }

    public ZonedDateTime nowIst() {
        return clock.instant().atZone(IST);
    }

    public Instant now() {
        return clock.instant();
    }

    public static boolean within(LocalTime t, LocalTime from, LocalTime to) {
        return !t.isBefore(from) && t.isBefore(to);
    }

    public Preference preference(Long customerId) {
        return messageJdbcRepository.findPreferenceByCustomerId(rs -> rs.next()
                ? new Preference(customerId, rs.getString(1), rs.getBoolean(2), ts(rs.getTimestamp(3)), rs.getBoolean(4),
                        rs.getBoolean(5), rs.getBoolean(6), rs.getString(7))
                : new Preference(customerId, "en", false, null, false, false, false, null), customerId);
    }

    private static Instant ts(Timestamp t) {
        return t == null ? null : t.toInstant();
    }

    /** Ensures a preference row exists (defaults: English, no WhatsApp opt-in, no AI consent). */
    public void ensurePreference(Long customerId) {
        messageJdbcRepository.ensurePreference(customerId);
    }

    /** @return reason of the active pause, if any (paused_until in the past counts as ended) */
    public Optional<String> activePause(Long loanId) {
        if (loanId == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(messageJdbcRepository.findActivePauseReason(loanId, nowIst().toLocalDate()));
    }

    /** Per-customer per-channel caps (day = IST calendar day, week = last 7 days); transactional messages excluded. */
    public boolean capReached(Long customerId, String channel) {
        var cap = messageJdbcRepository.findFrequencyCapByChannel(channel);
        if (cap == null) {
            return false;
        }
        Instant dayStart = nowIst().toLocalDate().atStartOfDay(IST).toInstant();
        Instant weekStart = nowIst().minusDays(7).toInstant();
        var counts = messageJdbcRepository.countRecentMessages(Timestamp.from(dayStart), customerId, channel, Timestamp.from(weekStart));
        return ((Number) counts.get("day")).intValue() >= cap[0] || ((Number) counts.get("week")).intValue() >= cap[1];
    }

    /** Approved template in the language, else English. */
    public Optional<Template> template(String code, String channel, String language) {
        for (String lang : language == null || "en".equals(language) ? new String[] {"en"} : new String[] {language, "en"}) {
            var t = messageJdbcRepository.findApprovedTemplate(rs -> rs.next()
                    ? new Template(code, channel, lang, rs.getString(1), rs.getString(2), rs.getString(3), rs.getBoolean(4))
                    : null, code, channel, lang);
            if (t != null) {
                return Optional.of(t);
            }
        }
        return Optional.empty();
    }

    public Optional<Script> approvedScript(String code, String language) {
        for (String lang : language == null || "en".equals(language) ? new String[] {"en"} : new String[] {language, "en"}) {
            var s = messageJdbcRepository.findApprovedScript(rs -> rs.next() ? new Script(rs.getLong(1), code, rs.getInt(2), lang, rs.getString(3),
                    rs.getString(4)) : null,
                    code, lang);
            if (s != null) {
                return Optional.of(s);
            }
        }
        return Optional.empty();
    }

    public String bankName() {
        return bankName;
    }

    /** Grievance officer line printed on every recovery communication (Blueprint 12.3 / 16.5). */
    public String grievance() {
        return grievanceOfficer + ", " + grievancePhone + ", " + grievanceEmail;
    }

    public String disclosure() {
        return disclosure.replace("{bank}", bankName);
    }

    public String optOut() {
        return optOut;
    }
}
