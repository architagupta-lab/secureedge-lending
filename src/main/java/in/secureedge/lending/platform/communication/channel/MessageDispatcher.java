package in.secureedge.lending.platform.communication.channel;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import in.secureedge.lending.platform.ai.api.AiContext;
import in.secureedge.lending.platform.ai.api.AiFeature;
import in.secureedge.lending.platform.ai.api.AiGateway;
import in.secureedge.lending.platform.ai.api.AiMode;
import in.secureedge.lending.platform.batch.api.BusinessDateService;
import in.secureedge.lending.platform.common.util.Masking;
import in.secureedge.lending.platform.common.util.PiiCrypto;
import in.secureedge.lending.platform.common.logging.PiiLogMasker;
import in.secureedge.lending.platform.communication.api.HumanContactRequested;
import in.secureedge.lending.platform.communication.channel.CommunicationRules.Preference;
import in.secureedge.lending.platform.customer.api.CustomerApi;
import in.secureedge.lending.platform.customer.api.CustomerContact;
import in.secureedge.lending.platform.document.api.DocumentApi;
import in.secureedge.lending.platform.integration.api.EmailPort;
import in.secureedge.lending.platform.integration.api.PaymentLinkPort;
import in.secureedge.lending.platform.integration.api.PushPort;
import in.secureedge.lending.platform.integration.api.VoicePort;
import in.secureedge.lending.platform.integration.api.WhatsAppPort;
import in.secureedge.lending.platform.notification.api.NotificationApi;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Sends queued journey messages (Blueprint 16.4) through their channel, enforcing the 16.5 guardrails at the moment
 * of sending. Each message is handled in its own transaction (a provider failure never blocks the rest); a message
 * outside its window stays QUEUED, one past its expiry becomes EXPIRED, and one that a guardrail stops becomes
 * SUPPRESSED with the reason - falling back to the step's fallback channel when the reason is "channel unavailable".
 */
@Component
public class MessageDispatcher {

    private static final Logger log = LoggerFactory.getLogger(MessageDispatcher.class);
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{(\\w+)}");
    /** Reasons that mean "this channel cannot reach the customer" - the step's fallback channel is tried. */
    private static final Set<String> FALLBACK_REASONS = Set.of("NO_OPT_IN", "NO_EMAIL", "NO_DEVICE", "NO_APPROVED_TEMPLATE",
            "NO_APPROVED_SCRIPT", "AI_OFF", "AI_SHADOW", "NO_AI_CONSENT", "NO_MOBILE", "CHANNEL_NOT_CONFIGURED");
    private static final int BATCH = 2000;

    public enum Result { SENT, NOT_NOW, SUPPRESSED, FAILED, EXPIRED, SKIPPED }

    private final JdbcTemplate jdbc;
    private final CommunicationRules rules;
    private final CustomerApi customers;
    private final NotificationApi notifications;
    private final WhatsAppPort whatsApp;
    private final EmailPort email;
    private final PushPort push;
    private final VoicePort voice;
    private final PaymentLinkPort paymentLinks;
    private final DocumentApi documents;
    private final AiGateway ai;
    private final PiiCrypto crypto;
    private final BusinessDateService businessDate;
    private final ApplicationEventPublisher events;
    private final ObjectMapper json;
    private final TransactionTemplate ownTx;

    @Value("${secureedge.communication.recording-retention-days:180}")
    private int retentionDays;

    @Value("${secureedge.communication.public-base-url:http://localhost:8080}")
    private String publicBaseUrl;

    @Value("${secureedge.communication.payment-link-validity-days:3}")
    private int linkValidityDays;

    public MessageDispatcher(JdbcTemplate jdbc, CommunicationRules rules, CustomerApi customers, NotificationApi notifications,
            WhatsAppPort whatsApp, EmailPort email, PushPort push, VoicePort voice, PaymentLinkPort paymentLinks,
            DocumentApi documents, AiGateway ai, PiiCrypto crypto, BusinessDateService businessDate,
            ApplicationEventPublisher events, ObjectMapper json, PlatformTransactionManager tm) {
        this.jdbc = jdbc;
        this.rules = rules;
        this.customers = customers;
        this.notifications = notifications;
        this.whatsApp = whatsApp;
        this.email = email;
        this.push = push;
        this.voice = voice;
        this.paymentLinks = paymentLinks;
        this.documents = documents;
        this.ai = ai;
        this.crypto = crypto;
        this.businessDate = businessDate;
        this.events = events;
        this.json = json;
        this.ownTx = new TransactionTemplate(tm);
        this.ownTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /** All due messages (scheduled every few minutes; also callable by operations). @return messages sent */
    public int dispatchDue() {
        return dispatch(jdbc.queryForList("""
                select id from com_message where status = 'QUEUED' and send_on <= ? order by id limit ?""", Long.class,
                businessDate.today(), BATCH));
    }

    /** Due messages of one loan - right after an event (disbursal, bounce, closure) commits. */
    public int dispatchLoan(Long loanId) {
        return dispatch(jdbc.queryForList("""
                select id from com_message where status = 'QUEUED' and loan_account_id = ? and send_on <= ? order by id""",
                Long.class, loanId, businessDate.today()));
    }

    @Scheduled(cron = "${secureedge.communication.dispatch-cron:0 */5 * * * *}", zone = "Asia/Kolkata")
    void scheduled() {
        try {
            dispatchDue();
        } catch (RuntimeException e) {
            log.error("Communication dispatch failed", e);
        }
    }

    private int dispatch(List<Long> ids) {
        int sent = 0;
        for (Long id : ids) {
            Result r;
            try {
                r = ownTx.execute(s -> dispatchOne(id));
            } catch (RuntimeException e) {
                log.error("Message {} could not be dispatched", id, e);
                r = Result.FAILED;
            }
            if (r == Result.SENT) {
                sent++;
            }
        }
        return sent;
    }

    // ------------------------------------------------------------------ one message

    private Result dispatchOne(Long id) {
        Map<String, Object> m = jdbc.query("""
                select id, loan_account_id, customer_id, step_id, dedupe_key, channel, template_code, category, mandatory, language,
                  params::text as params, attachment_doc_ids, send_on, send_from, send_to, expires_on, attempts
                from com_message where id = ? and status = 'QUEUED' for update skip locked""",
                rs -> rs.next() ? row(rs) : null, id);
        if (m == null) {
            return Result.SKIPPED;
        }
        LocalDate today = businessDate.today();
        if (((LocalDate) m.get("expires_on")).isBefore(today)) {
            status(id, "EXPIRED", "NOT_SENT_IN_TIME");
            return Result.EXPIRED;
        }
        if (((LocalDate) m.get("send_on")).isAfter(today)) {
            return Result.NOT_NOW;
        }
        String channel = (String) m.get("channel");
        String category = (String) m.get("category");
        LocalTime now = rules.nowIst().toLocalTime();
        boolean bound = !"TRANSACTIONAL".equals(category) || "VOICE_BOT".equals(channel) || "HUMAN_CALL".equals(channel);
        if (!CommunicationRules.within(now, (LocalTime) m.get("send_from"), (LocalTime) m.get("send_to"))
                || bound && !CommunicationRules.within(now, CommunicationRules.HARD_FROM, CommunicationRules.HARD_TO)) {
            return Result.NOT_NOW;
        }
        Long loanId = (Long) m.get("loan_account_id");
        Long customerId = (Long) m.get("customer_id");
        if (Set.of("REMINDER", "RECOVERY").contains(category)) {
            var pause = rules.activePause(loanId);
            if (pause.isPresent()) {
                return suppress(m, "PAUSED_" + pause.get());
            }
        }
        CustomerContact contact = customers.contactFor(customerId).orElse(null);
        if (contact == null) {
            return suppress(m, "NO_CONTACT");
        }
        Preference pref = rules.preference(customerId);
        Map<String, String> params = params((String) m.get("params"));
        params.putIfAbsent("name", contact.name());
        params.put("bank", rules.bankName());
        params.put("grievance", rules.grievance());
        try {
            return switch (channel) {
                case "SMS" -> sms(m, contact, params);
                case "WHATSAPP" -> whatsApp(m, contact, pref, params);
                case "EMAIL" -> email(m, contact, pref, params);
                case "PUSH" -> push(m, pref, params);
                case "VOICE_BOT" -> voiceBot(m, contact, pref, params);
                case "HUMAN_CALL" -> humanCall(m, params);
                default -> suppress(m, "UNKNOWN_CHANNEL");
            };
        } catch (RuntimeException e) {
            int attempts = (Integer) m.get("attempts") + 1;
            jdbc.update("update com_message set attempts = ?, status = ?, status_reason = ? where id = ?", attempts,
                    attempts >= 3 ? "FAILED" : "QUEUED", "PROVIDER_ERROR " + e.getClass().getSimpleName(), id);
            log.warn("Message {} via {} failed (attempt {}): {}", id, channel, attempts, e.getMessage());
            return Result.FAILED;
        }
    }

    private Result sms(Map<String, Object> m, CustomerContact c, Map<String, String> params) {
        if (blank(c.mobile())) {
            return suppress(m, "NO_MOBILE");
        }
        String code = (String) m.get("template_code");
        if (notifications.renderSms(code, Map.of()).contains("{payLink}")) {
            paymentLink(m, params);
        }
        if (overCap(m)) {
            return suppressNoFallback(m, "FREQUENCY_CAP");
        }
        String ref = notifications.sendSms(c.mobile(), code, params, Set.of(), "COM-" + m.get("id"));
        return sent(m, ref, Masking.last4(c.mobile()), crypto.hash(c.mobile()), mask(notifications.renderSms(code, params), c),
                null);
    }

    private Result whatsApp(Map<String, Object> m, CustomerContact c, Preference p, Map<String, String> params) {
        if (blank(c.mobile())) {
            return suppress(m, "NO_MOBILE");
        }
        if (!whatsApp.available()) {
            return suppress(m, "CHANNEL_NOT_CONFIGURED");
        }
        if (!p.whatsappOptIn()) {
            return suppress(m, "NO_OPT_IN");
        }
        var t = rules.template((String) m.get("template_code"), "WHATSAPP", p.language());
        if (t.isEmpty() || t.get().providerTemplateId() == null) {
            return suppress(m, "NO_APPROVED_TEMPLATE"); // outside the 24 h session only Meta-approved templates
        }
        if (overCap(m)) {
            return suppressNoFallback(m, "FREQUENCY_CAP");
        }
        if (t.get().body().contains("{payLink}")) {
            paymentLink(m, params);
        }
        String text = render(t.get().body(), params);
        String ref = whatsApp.sendTemplate(c.mobile(), t.get().providerTemplateId(), t.get().language(),
                orderedValues(t.get().body(), params), text, "COM-" + m.get("id"));
        return sent(m, ref, Masking.last4(c.mobile()), crypto.hash(c.mobile()), mask(text, c), t.get().language());
    }

    private Result email(Map<String, Object> m, CustomerContact c, Preference p, Map<String, String> params) {
        if (blank(c.email())) {
            return suppress(m, "NO_EMAIL");
        }
        boolean mandatory = Boolean.TRUE.equals(m.get("mandatory"));
        if (!mandatory && p.emailOptOut()) {
            return suppress(m, "EMAIL_OPT_OUT");
        }
        var t = rules.template((String) m.get("template_code"), "EMAIL", p.language());
        if (t.isEmpty()) {
            return suppress(m, "NO_APPROVED_TEMPLATE");
        }
        if (overCap(m)) {
            return suppressNoFallback(m, "FREQUENCY_CAP");
        }
        if (t.get().body().contains("{payLink}")) {
            paymentLink(m, params);
        }
        String subject = render(t.get().subject() == null ? rules.bankName() : t.get().subject(), params);
        StringBuilder body = new StringBuilder(render(t.get().body(), params));
        if ("RECOVERY".equals(m.get("category"))) {
            body.append("\n\nGrievance redressal: ").append(rules.grievance());
        }
        if (!mandatory) {
            body.append("\n\nTo stop these e-mails: ").append(publicBaseUrl)
                    .append("/api/v1/public/communication/unsubscribe?c=").append(c.customerId())
                    .append("&t=").append(unsubscribeToken(c.customerId()));
        }
        List<EmailPort.Attachment> files = new ArrayList<>();
        String docs = (String) m.get("attachment_doc_ids");
        if (!blank(docs)) {
            for (String d : docs.split(",")) {
                var content = documents.open(Long.valueOf(d.trim()));
                files.add(new EmailPort.Attachment(content.fileName(), content.contentType(), content.content()));
            }
        }
        String ref = email.send(c.email(), subject, body.toString(), "COM-" + m.get("id"), files);
        return sent(m, ref, Masking.email(c.email()), crypto.hash(c.email().toLowerCase(java.util.Locale.ROOT)),
                mask(subject + "\n" + body, c), t.get().language());
    }

    private Result push(Map<String, Object> m, Preference p, Map<String, String> params) {
        if (!push.available()) {
            return suppress(m, "CHANNEL_NOT_CONFIGURED");
        }
        if (p.pushTokenEnc() == null) {
            return suppress(m, "NO_DEVICE");
        }
        var t = rules.template((String) m.get("template_code"), "PUSH", p.language());
        if (t.isEmpty()) {
            return suppress(m, "NO_APPROVED_TEMPLATE");
        }
        if (overCap(m)) {
            return suppressNoFallback(m, "FREQUENCY_CAP");
        }
        String title = render(t.get().subject() == null ? rules.bankName() : t.get().subject(), params);
        String body = render(t.get().body(), params);
        String ref = push.send(crypto.decrypt(p.pushTokenEnc()), title, body, "COM-" + m.get("id"));
        return sent(m, ref, "app", null, PiiLogMasker.mask(title + "\n" + body), t.get().language());
    }

    /**
     * Voice bot: never beyond 90 DPD, never after "stop calls", only with the VOICE_AGENT switch and the customer's AI
     * consent, only with an approved script that starts with the automated-call disclosure.
     */
    private Result voiceBot(Map<String, Object> m, CustomerContact c, Preference p, Map<String, String> params) {
        if (Integer.parseInt(params.getOrDefault("dpd", "0")) > 90) {
            return suppress(m, "NO_BOT_CALLS_90_PLUS");
        }
        if (p.voiceBotOptOut()) {
            return suppressNoFallback(m, "STOP_CALLS");
        }
        if (blank(c.mobile())) {
            return suppress(m, "NO_MOBILE");
        }
        if (!voice.available()) {
            return suppress(m, "CHANNEL_NOT_CONFIGURED");
        }
        Long loanId = (Long) m.get("loan_account_id");
        var ctx = new AiContext("LMS_LOAN", loanId, params.get("productCode"),
                params.containsKey("branchId") ? Long.valueOf(params.get("branchId")) : null, "VOICE", p.aiConsent());
        AiMode mode = ai.modeFor(AiFeature.VOICE_AGENT, ctx);
        if (mode == AiMode.OFF) {
            return suppress(m, "AI_OFF");
        }
        if (mode == AiMode.SHADOW) {
            return suppress(m, "AI_SHADOW");
        }
        if (!p.aiConsent()) {
            return suppress(m, "NO_AI_CONSENT");
        }
        if (mode == AiMode.ASSIST) {
            events.publishEvent(new HumanContactRequested(loanId, c.customerId(), "VOICE_BOT_ASSIST",
                    "Voice bot in ASSIST mode - call the borrower using script " + m.get("template_code")));
            jdbc.update("update com_message set status = 'SENT', sent_at = ?, attempts = attempts + 1, status_reason = ?, "
                    + "dest_masked = 'TELECALLER' where id = ?", Timestamp.from(rules.now()), "HANDED_TO_TELECALLER", m.get("id"));
            return Result.SENT;
        }
        var script = rules.approvedScript((String) m.get("template_code"), p.language());
        if (script.isEmpty()) {
            return suppress(m, "NO_APPROVED_SCRIPT");
        }
        if (overCap(m)) {
            return suppressNoFallback(m, "FREQUENCY_CAP");
        }
        if (script.get().body().contains("{payLink}")) {
            paymentLink(m, params);
        }
        Map<String, String> sp = new HashMap<>(params);
        sp.put("disclosure", rules.disclosure());
        sp.put("optOut", rules.optOut());
        String text = render(script.get().body(), sp);
        String callId = voice.placeCall(c.mobile(), script.get().code(), script.get().version(), script.get().language(), text,
                "COM-" + m.get("id"));
        jdbc.update("""
                insert into com_call (loan_account_id, customer_id, message_id, agent_type, script_code, script_version,
                  provider_call_id, status, start_at, retain_until) values (?, ?, ?, 'AI', ?, ?, ?, 'PLACED', ?, ?)""",
                loanId, c.customerId(), m.get("id"), script.get().code(), script.get().version(), callId,
                Timestamp.from(rules.now()), businessDate.today().plusDays(retentionDays));
        return sent(m, callId, Masking.last4(c.mobile()), crypto.hash(c.mobile()), mask(text, c), script.get().language());
    }

    private Result humanCall(Map<String, Object> m, Map<String, String> params) {
        String reason = switch ((String) m.get("template_code")) {
            case "BROKEN_PTP_FOLLOWUP" -> "Promise to pay broken - follow-up call";
            case "BOUNCE_CALL" -> "EMI bounced - call the borrower (voice bot unavailable)";
            default -> "Journey step " + m.get("template_code");
        };
        events.publishEvent(new HumanContactRequested((Long) m.get("loan_account_id"), (Long) m.get("customer_id"), "JOURNEY",
                reason));
        jdbc.update("update com_message set status = 'SENT', sent_at = ?, attempts = attempts + 1, dest_masked = 'TELECALLER', "
                + "content_masked = ? where id = ?", Timestamp.from(rules.now()), reason, m.get("id"));
        return Result.SENT;
    }

    // ------------------------------------------------------------------ helpers

    private Result sent(Map<String, Object> m, String providerRef, String destMasked, String destHash, String content,
            String language) {
        jdbc.update("""
                update com_message set status = 'SENT', sent_at = ?, attempts = attempts + 1, provider_ref = ?, dest_masked = ?,
                  dest_hash = ?, content_masked = ?, language = coalesce(?, language), status_reason = null where id = ?""",
                Timestamp.from(rules.now()), providerRef, destMasked, destHash,
                content == null ? null : content.substring(0, Math.min(content.length(), 2000)), language, m.get("id"));
        return Result.SENT;
    }

    /** Frequency caps (16.5) are checked last, so a specific reason (opt-out, no consent) is recorded first. */
    private boolean overCap(Map<String, Object> m) {
        return !"TRANSACTIONAL".equals(m.get("category")) && rules.capReached((Long) m.get("customer_id"), (String) m.get("channel"));
    }

    private Result suppressNoFallback(Map<String, Object> m, String reason) {
        status((Long) m.get("id"), "SUPPRESSED", reason);
        return Result.SUPPRESSED;
    }

    /** Suppresses and, when the channel could not reach the customer, queues and sends the step's fallback. */
    private Result suppress(Map<String, Object> m, String reason) {
        status((Long) m.get("id"), "SUPPRESSED", reason);
        String key = (String) m.get("dedupe_key");
        if (m.get("step_id") == null || !FALLBACK_REASONS.contains(reason) || key.endsWith("/FB")) {
            return Result.SUPPRESSED;
        }
        var fb = jdbc.query("select fallback_channel, fallback_template from com_journey_step where id = ?",
                rs -> rs.next() && rs.getString(1) != null ? new String[] {rs.getString(1), rs.getString(2)} : null,
                m.get("step_id"));
        if (fb == null) {
            return Result.SUPPRESSED;
        }
        Long fbId = jdbc.query("""
                insert into com_message (loan_account_id, customer_id, step_id, dedupe_key, channel, template_code, category, mandatory,
                  language, params, attachment_doc_ids, send_on, send_from, send_to, expires_on, status, status_reason)
                select loan_account_id, customer_id, step_id, dedupe_key || '/FB', ?, ?, category, mandatory, language, params,
                  attachment_doc_ids, send_on, send_from, send_to, expires_on, 'QUEUED', ?
                from com_message where id = ? on conflict (dedupe_key) do nothing returning id""",
                rs -> rs.next() ? rs.getLong(1) : null, fb[0], fb[1], "FALLBACK_FOR " + reason, m.get("id"));
        return fbId == null ? Result.SUPPRESSED : dispatchOne(fbId);
    }

    private void status(Long id, String status, String reason) {
        jdbc.update("update com_message set status = ?, status_reason = ? where id = ?", status, reason, id);
    }

    /** Creates (once per message) a UPI link for the amount the step asked to collect. */
    private void paymentLink(Map<String, Object> m, Map<String, String> params) {
        BigDecimal amount = params.containsKey("payAmount") ? new BigDecimal(params.get("payAmount")) : BigDecimal.ZERO;
        if (amount.signum() <= 0 || m.get("loan_account_id") == null || !paymentLinks.available()) {
            params.put("payLink", "your branch");
            return;
        }
        LocalDate expires = businessDate.today().plusDays(linkValidityDays);
        var link = paymentLinks.create(params.get("loanNo"), amount, expires, "COM-" + m.get("id"));
        jdbc.update("""
                insert into com_payment_link (link_id, loan_account_id, loan_no, amount, url, status, expires_on)
                values (?, ?, ?, ?, ?, 'ACTIVE', ?)""", link.linkId(), m.get("loan_account_id"), params.get("loanNo"), amount,
                link.url(), expires);
        params.put("payLink", link.url());
    }

    public static String render(String text, Map<String, String> params) {
        Matcher x = PLACEHOLDER.matcher(text);
        StringBuilder sb = new StringBuilder();
        while (x.find()) {
            String v = params.get(x.group(1));
            x.appendReplacement(sb, Matcher.quoteReplacement(v != null ? v : x.group()));
        }
        x.appendTail(sb);
        return sb.toString();
    }

    private static List<String> orderedValues(String text, Map<String, String> params) {
        List<String> out = new ArrayList<>();
        Matcher x = PLACEHOLDER.matcher(text);
        while (x.find()) {
            out.add(params.getOrDefault(x.group(1), ""));
        }
        return out;
    }

    /** Stored content never holds the customer's name, mobile, e-mail or account numbers. */
    private static String mask(String text, CustomerContact c) {
        String t = text;
        if (!blank(c.name())) {
            t = t.replace(c.name(), c.name().charAt(0) + "***");
        }
        return PiiLogMasker.mask(t);
    }

    public String unsubscribeToken(Long customerId) {
        return crypto.hash("UNSUBSCRIBE:" + customerId);
    }

    private Map<String, String> params(String s) {
        try {
            return new HashMap<>(json.readValue(s, new TypeReference<Map<String, String>>() { }));
        } catch (Exception e) {
            throw new IllegalStateException("Bad message params", e);
        }
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    private static Map<String, Object> row(java.sql.ResultSet rs) throws java.sql.SQLException {
        Map<String, Object> m = new HashMap<>();
        m.put("id", rs.getLong("id"));
        m.put("loan_account_id", (Long) rs.getObject("loan_account_id", Long.class));
        m.put("customer_id", rs.getLong("customer_id"));
        m.put("step_id", (Long) rs.getObject("step_id", Long.class));
        m.put("dedupe_key", rs.getString("dedupe_key"));
        m.put("channel", rs.getString("channel"));
        m.put("template_code", rs.getString("template_code"));
        m.put("category", rs.getString("category"));
        m.put("mandatory", rs.getBoolean("mandatory"));
        m.put("language", rs.getString("language"));
        m.put("params", rs.getString("params"));
        m.put("attachment_doc_ids", rs.getString("attachment_doc_ids"));
        m.put("send_on", rs.getDate("send_on").toLocalDate());
        m.put("send_from", rs.getTime("send_from").toLocalTime());
        m.put("send_to", rs.getTime("send_to").toLocalTime());
        m.put("expires_on", rs.getDate("expires_on").toLocalDate());
        m.put("attempts", rs.getInt("attempts"));
        return m;
    }
}
