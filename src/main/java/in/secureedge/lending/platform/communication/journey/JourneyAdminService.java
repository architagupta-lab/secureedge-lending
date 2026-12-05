package in.secureedge.lending.platform.communication.journey;

import in.secureedge.lending.platform.audit.api.AuditApi;
import in.secureedge.lending.platform.common.exception.BusinessException;
import in.secureedge.lending.platform.common.exception.NotFoundException;
import in.secureedge.lending.platform.communication.channel.CommunicationRules;
import in.secureedge.lending.platform.notification.api.NotificationApi;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Journey configuration (Blueprint 16.4 / 16.7) with the 16.5 guardrails checked on every change: calls and reminders
 * only inside 08:00-19:00, no voice bot beyond 90 DPD, recovery templates carry the grievance officer, templates and
 * scripts must exist and be approved. Every change is audited.
 */
@Service
public class JourneyAdminService {

    private static final String AUDIT = "COM_JOURNEY_STEP";
    private static final Set<String> CHANNELS = Set.of("SMS", "WHATSAPP", "EMAIL", "PUSH", "VOICE_BOT", "HUMAN_CALL");
    private static final Set<String> CATEGORIES = Set.of("TRANSACTIONAL", "REMINDER", "RECOVERY", "ENGAGEMENT");
    private static final Set<String> CONDITIONS = Set.of("ALWAYS", "AUTO_DEBIT", "NOT_AUTO_DEBIT", "HIGH_RISK");
    private static final Set<String> TRIGGERS = Set.of("DISBURSAL", "DUE_MINUS_N", "BOUNCE", "DPD", "PTP_BROKEN", "CLOSURE");

    private final JdbcTemplate jdbc;
    private final JourneyEngine engine;
    private final NotificationApi notifications;
    private final AuditApi audit;
    private final Clock clock;

    public JourneyAdminService(JdbcTemplate jdbc, JourneyEngine engine, NotificationApi notifications, AuditApi audit, Clock clock) {
        this.jdbc = jdbc;
        this.engine = engine;
        this.notifications = notifications;
        this.audit = audit;
        this.clock = clock;
    }

    /** Full definition of a step; on update, null fields keep their current value. */
    public record StepDef(String journeyCode, Integer stepNo, String trigger, Integer offsetDays, Integer dpdFrom, Integer dpdTo,
            String condition, String channel, String templateCode, String category, Boolean mandatory, Boolean aiEnabled,
            String hoursFrom, String hoursTo, Integer frequencyCap, String fallbackChannel, String fallbackTemplate,
            Boolean active) {
    }

    @Transactional(readOnly = true)
    public Map<String, Object> journeys() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("journeys", jdbc.queryForList("select code, name, active from com_journey order by code"));
        out.put("steps", jdbc.queryForList("""
                select id, journey_code, step_no, trigger, offset_days, dpd_from, dpd_to, condition, channel, template_code, category,
                  mandatory, ai_enabled, to_char(hours_from, 'HH24:MI') as hours_from, to_char(hours_to, 'HH24:MI') as hours_to,
                  frequency_cap, fallback_channel, fallback_template, active, updated_at
                from com_journey_step order by journey_code, step_no"""));
        out.put("frequencyCaps", jdbc.queryForList("select channel, per_day, per_week from com_frequency_cap order by channel"));
        out.put("templates", jdbc.queryForList("""
                select code, channel, language, subject, body, provider_template_id, approved from com_template order by code, channel, language"""));
        return out;
    }

    @Transactional
    public Map<String, Object> addStep(StepDef d, Long userId) {
        if (d.journeyCode() == null || d.stepNo() == null || d.trigger() == null || d.channel() == null || d.templateCode() == null
                || d.category() == null) {
            throw new BusinessException("COM-100", "journeyCode, stepNo, trigger, channel, templateCode and category are required");
        }
        StepDef full = new StepDef(d.journeyCode(), d.stepNo(), d.trigger(), nz(d.offsetDays(), 0), d.dpdFrom(), d.dpdTo(),
                d.condition() == null ? "ALWAYS" : d.condition(), d.channel(), d.templateCode(), d.category(),
                d.mandatory() == null || d.mandatory(), Boolean.TRUE.equals(d.aiEnabled()),
                d.hoursFrom() == null ? "09:00" : d.hoursFrom(), d.hoursTo() == null ? "19:00" : d.hoursTo(), nz(d.frequencyCap(), 0),
                d.fallbackChannel(), d.fallbackTemplate(), d.active() == null || d.active());
        validate(full);
        Long id = jdbc.queryForObject("""
                insert into com_journey_step (journey_code, step_no, trigger, offset_days, dpd_from, dpd_to, condition, channel,
                  template_code, category, mandatory, ai_enabled, hours_from, hours_to, frequency_cap, fallback_channel,
                  fallback_template, active, updated_by, updated_at)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::time, ?::time, ?, ?, ?, ?, ?, ?) returning id""", Long.class,
                full.journeyCode(), full.stepNo(), full.trigger(), full.offsetDays(), full.dpdFrom(), full.dpdTo(), full.condition(),
                full.channel(), full.templateCode(), full.category(), full.mandatory(), full.aiEnabled(), full.hoursFrom(),
                full.hoursTo(), full.frequencyCap(), full.fallbackChannel(), full.fallbackTemplate(), full.active(), userId,
                Timestamp.from(clock.instant()));
        audit.record(AUDIT, id, "CREATE", null, full);
        engine.invalidate();
        return step(id);
    }

    @Transactional
    public Map<String, Object> updateStep(Long id, StepDef c, Long userId) {
        Map<String, Object> cur = step(id);
        StepDef merged = new StepDef((String) cur.get("journey_code"), (Integer) cur.get("step_no"), (String) cur.get("trigger"),
                nz(c.offsetDays(), (Integer) cur.get("offset_days")), c.dpdFrom() != null ? c.dpdFrom() : (Integer) cur.get("dpd_from"),
                c.dpdTo() != null ? c.dpdTo() : (Integer) cur.get("dpd_to"), or(c.condition(), cur.get("condition")),
                or(c.channel(), cur.get("channel")), or(c.templateCode(), cur.get("template_code")), or(c.category(), cur.get("category")),
                c.mandatory() != null ? c.mandatory() : (Boolean) cur.get("mandatory"),
                c.aiEnabled() != null ? c.aiEnabled() : (Boolean) cur.get("ai_enabled"), or(c.hoursFrom(), cur.get("hours_from")),
                or(c.hoursTo(), cur.get("hours_to")), nz(c.frequencyCap(), (Integer) cur.get("frequency_cap")),
                c.fallbackChannel() != null ? emptyToNull(c.fallbackChannel()) : (String) cur.get("fallback_channel"),
                c.fallbackTemplate() != null ? emptyToNull(c.fallbackTemplate()) : (String) cur.get("fallback_template"),
                c.active() != null ? c.active() : (Boolean) cur.get("active"));
        validate(merged);
        jdbc.update("""
                update com_journey_step set offset_days = ?, dpd_from = ?, dpd_to = ?, condition = ?, channel = ?, template_code = ?,
                  category = ?, mandatory = ?, ai_enabled = ?, hours_from = ?::time, hours_to = ?::time, frequency_cap = ?,
                  fallback_channel = ?, fallback_template = ?, active = ?, updated_by = ?, updated_at = ? where id = ?""",
                merged.offsetDays(), merged.dpdFrom(), merged.dpdTo(), merged.condition(), merged.channel(), merged.templateCode(),
                merged.category(), merged.mandatory(), merged.aiEnabled(), merged.hoursFrom(), merged.hoursTo(),
                merged.frequencyCap(), merged.fallbackChannel(), merged.fallbackTemplate(), merged.active(), userId,
                Timestamp.from(clock.instant()), id);
        audit.record(AUDIT, id, "UPDATE", cur, merged);
        engine.invalidate();
        return step(id);
    }

    @Transactional
    public List<Map<String, Object>> updateCap(String channel, int perDay, int perWeek, Long userId) {
        if (perDay < 1 || perWeek < perDay) {
            throw new BusinessException("COM-109", "Caps need per_day >= 1 and per_week >= per_day");
        }
        var old = jdbc.queryForList("select per_day, per_week from com_frequency_cap where channel = ?", channel);
        if (old.isEmpty()) {
            throw new NotFoundException("COM-404", "No frequency cap for channel " + channel);
        }
        jdbc.update("update com_frequency_cap set per_day = ?, per_week = ? where channel = ?", perDay, perWeek, channel);
        audit.record("COM_FREQUENCY_CAP", 0L, "UPDATE", Map.of("channel", channel, "old", old.get(0)),
                Map.of("perDay", perDay, "perWeek", perWeek, "by", userId));
        return jdbc.queryForList("select channel, per_day, per_week from com_frequency_cap order by channel");
    }

    // ------------------------------------------------------------------ guardrail validation

    void validate(StepDef d) {
        if (!TRIGGERS.contains(d.trigger()) || !CHANNELS.contains(d.channel()) || !CATEGORIES.contains(d.category())
                || !CONDITIONS.contains(d.condition())) {
            throw new BusinessException("COM-100", "Unknown trigger, channel, category or condition");
        }
        LocalTime from = time(d.hoursFrom());
        LocalTime to = time(d.hoursTo());
        if (!from.isBefore(to)) {
            throw new BusinessException("COM-100", "hoursFrom must be before hoursTo");
        }
        boolean call = "VOICE_BOT".equals(d.channel()) || "HUMAN_CALL".equals(d.channel());
        if ((call || !"TRANSACTIONAL".equals(d.category()))
                && (from.isBefore(CommunicationRules.HARD_FROM) || to.isAfter(CommunicationRules.HARD_TO))) {
            throw new BusinessException("COM-101", "Calls and reminder / recovery messages are allowed only between 08:00 and 19:00");
        }
        if ("DPD".equals(d.trigger())) {
            if (d.dpdFrom() == null || d.dpdTo() == null || d.dpdFrom() < 1 || d.dpdFrom() > d.dpdTo()) {
                throw new BusinessException("COM-100", "DPD steps need 1 <= dpdFrom <= dpdTo");
            }
            if ("VOICE_BOT".equals(d.channel()) && d.dpdTo() > 90) {
                throw new BusinessException("COM-102", "No bot calls beyond 90 DPD - accounts move to legal / field recovery");
            }
        }
        if (call && "TRANSACTIONAL".equals(d.category())) {
            throw new BusinessException("COM-100", "Calls cannot be TRANSACTIONAL - they are reminder or recovery contacts");
        }
        if (!"EMAIL".equals(d.channel()) && !d.mandatory()) {
            throw new BusinessException("COM-100", "Only e-mail steps can be non-mandatory (they carry an unsubscribe link)");
        }
        checkTemplate(d.channel(), d.templateCode(), d.category());
        if ((d.fallbackChannel() == null) != (d.fallbackTemplate() == null)) {
            throw new BusinessException("COM-100", "Fallback needs both a channel and a template");
        }
        if (d.fallbackChannel() != null) {
            if ("VOICE_BOT".equals(d.fallbackChannel()) || d.fallbackChannel().equals(d.channel())) {
                throw new BusinessException("COM-100", "Fallback must be a different channel and not the voice bot");
            }
            checkTemplate(d.fallbackChannel(), d.fallbackTemplate(), d.category());
        }
    }

    private void checkTemplate(String channel, String code, String category) {
        boolean recovery = "RECOVERY".equals(category);
        switch (channel) {
            case "SMS" -> {
                if (!notifications.hasSmsTemplate(code)) {
                    throw new BusinessException("COM-103", "No DLT-registered SMS template " + code);
                }
                if (recovery && !notifications.renderSms(code, Map.of()).contains("{grievance}")) {
                    throw new BusinessException("COM-104", "Recovery SMS " + code + " must carry the grievance officer ({grievance})");
                }
            }
            case "WHATSAPP", "EMAIL", "PUSH" -> {
                List<String> bodies = jdbc.queryForList("""
                        select body from com_template where code = ? and channel = ? and approved
                        and (channel <> 'WHATSAPP' or provider_template_id is not null)""", String.class, code, channel);
                if (bodies.isEmpty()) {
                    throw new BusinessException("COM-103", "No approved " + channel + " template " + code
                            + ("WHATSAPP".equals(channel) ? " (Meta-approved template id required)" : ""));
                }
                // e-mail gets the grievance footer automatically; WhatsApp / push text is fixed by the approved template
                if (recovery && !"EMAIL".equals(channel) && bodies.stream().anyMatch(b -> !b.contains("{grievance}"))) {
                    throw new BusinessException("COM-104", "Recovery " + channel + " template " + code + " must carry {grievance}");
                }
            }
            case "VOICE_BOT" -> {
                Long n = jdbc.queryForObject("select count(*) from com_script where code = ? and status = 'APPROVED'", Long.class, code);
                if (n == null || n == 0) {
                    throw new BusinessException("COM-103", "No approved call script " + code);
                }
            }
            default -> {
                // HUMAN_CALL: the code is the call-back reason shown to the tele-caller
            }
        }
    }

    private Map<String, Object> step(Long id) {
        var rows = jdbc.queryForList("""
                select id, journey_code, step_no, trigger, offset_days, dpd_from, dpd_to, condition, channel, template_code, category,
                  mandatory, ai_enabled, to_char(hours_from, 'HH24:MI') as hours_from, to_char(hours_to, 'HH24:MI') as hours_to,
                  frequency_cap, fallback_channel, fallback_template, active from com_journey_step where id = ?""", id);
        if (rows.isEmpty()) {
            throw new NotFoundException("COM-404", "Journey step not found");
        }
        return rows.get(0);
    }

    private static LocalTime time(String s) {
        try {
            return LocalTime.parse(s);
        } catch (RuntimeException e) {
            throw new BusinessException("COM-100", "Times are HH:mm");
        }
    }

    private static int nz(Integer v, int dflt) {
        return v != null ? v : dflt;
    }

    private static String or(String v, Object cur) {
        return v != null ? v : (String) cur;
    }

    private static String emptyToNull(String s) {
        return s.isBlank() ? null : s;
    }
}
