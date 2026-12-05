package in.secureedge.lending.platform.communication.conversation;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import in.secureedge.lending.platform.ai.api.AiContext;
import in.secureedge.lending.platform.ai.api.AiFeature;
import in.secureedge.lending.platform.ai.api.AiGateway;
import in.secureedge.lending.platform.ai.api.AiResult;
import in.secureedge.lending.platform.audit.api.AuditApi;
import in.secureedge.lending.platform.batch.api.BusinessDateService;
import in.secureedge.lending.platform.common.conduct.CustomerIntents;
import in.secureedge.lending.platform.common.conduct.CustomerIntents.Intent;
import in.secureedge.lending.platform.common.conduct.RecoveryConduct;
import in.secureedge.lending.platform.common.util.PiiCrypto;
import in.secureedge.lending.platform.common.exception.BusinessException;
import in.secureedge.lending.platform.common.exception.NotFoundException;
import in.secureedge.lending.platform.common.logging.PiiLogMasker;
import in.secureedge.lending.platform.communication.api.CommunicationApi.PreferenceChange;
import in.secureedge.lending.platform.communication.api.HumanContactRequested;
import in.secureedge.lending.platform.communication.api.PromiseToPayCaptured;
import in.secureedge.lending.platform.communication.channel.CommunicationRules;
import in.secureedge.lending.platform.communication.channel.MessageDispatcher;
import in.secureedge.lending.platform.customer.api.CustomerApi;
import in.secureedge.lending.platform.integration.api.PaymentLinkPort;
import in.secureedge.lending.platform.integration.api.VoicePort;
import in.secureedge.lending.platform.integration.api.WhatsAppPort;
import in.secureedge.lending.platform.notification.api.NotificationApi;
import java.math.BigDecimal;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Inbound side of the journeys (Blueprint 16.4 / 16.6 conversation): WhatsApp replies and delivery receipts, voice-bot
 * call outcomes, e-mail unsubscribe. "Talk to a human", "stop calls", disputes and complaints are honoured at any time
 * (16.5); promises to pay go to collections as events. The WhatsApp bot uses WHATSAPP_BOT when it is applied and the
 * keyword rules otherwise; a reply that looks like a prompt-injection attempt is routed to a person.
 */
@Service
public class ConversationService {

    private static final int PTP_MAX_DAYS = 30;

    private final JdbcTemplate jdbc;
    private final CommunicationRules rules;
    private final CustomerActions actions;
    private final MessageDispatcher dispatcher;
    private final WhatsAppPort whatsApp;
    private final VoicePort voice;
    private final PaymentLinkPort paymentLinks;
    private final AiGateway ai;
    private final PiiCrypto crypto;
    private final CustomerApi customers;
    private final NotificationApi notifications;
    private final ApplicationEventPublisher events;
    private final AuditApi audit;
    private final BusinessDateService businessDate;
    private final ObjectMapper json;

    public ConversationService(JdbcTemplate jdbc, CommunicationRules rules, CustomerActions actions, MessageDispatcher dispatcher,
            WhatsAppPort whatsApp, VoicePort voice, PaymentLinkPort paymentLinks, AiGateway ai, PiiCrypto crypto,
            CustomerApi customers, NotificationApi notifications, ApplicationEventPublisher events, AuditApi audit,
            BusinessDateService businessDate, ObjectMapper json) {
        this.jdbc = jdbc;
        this.rules = rules;
        this.actions = actions;
        this.dispatcher = dispatcher;
        this.whatsApp = whatsApp;
        this.voice = voice;
        this.paymentLinks = paymentLinks;
        this.ai = ai;
        this.crypto = crypto;
        this.customers = customers;
        this.notifications = notifications;
        this.events = events;
        this.audit = audit;
        this.businessDate = businessDate;
        this.json = json;
    }

    // ------------------------------------------------------------------ WhatsApp

    /** BSP webhook: {"type":"message","messageId","from","text"} or {"type":"status","messageId","status":"DELIVERED|READ|FAILED"}. */
    @Transactional
    public Map<String, Object> whatsAppWebhook(String rawBody, String signature) {
        if (!whatsApp.verifyCallback(rawBody, signature)) {
            throw new BusinessException("COM-110", "Invalid webhook signature");
        }
        JsonNode b = read(rawBody);
        String ref = b.path("messageId").asText();
        if ("status".equals(b.path("type").asText())) {
            return Map.of("updated", deliveryStatus(ref, b.path("status").asText()));
        }
        return inbound(ref, b.path("from").asText(), b.path("text").asText());
    }

    private int deliveryStatus(String providerRef, String status) {
        Timestamp now = Timestamp.from(rules.now());
        return switch (status) {
            case "DELIVERED" -> jdbc.update("""
                    update com_message set status = 'DELIVERED', delivered_at = ? where provider_ref = ? and status = 'SENT'""",
                    now, providerRef);
            case "READ" -> jdbc.update("""
                    update com_message set status = 'READ', read_at = ?, delivered_at = coalesce(delivered_at, ?)
                    where provider_ref = ? and status in ('SENT','DELIVERED')""", now, now, providerRef);
            case "FAILED" -> jdbc.update("""
                    update com_message set status = 'FAILED', status_reason = 'PROVIDER_REPORTED_FAILURE'
                    where provider_ref = ? and status in ('SENT','DELIVERED')""", providerRef);
            default -> 0;
        };
    }

    private Map<String, Object> inbound(String providerRef, String from, String text) {
        Long seen = jdbc.queryForObject("select count(*) from com_conversation where provider_ref = ?", Long.class, providerRef);
        if (seen != null && seen > 0) {
            return Map.of("duplicate", true);
        }
        Map<String, Object> last = jdbc.query("""
                select id, customer_id, loan_account_id, params::text as params from com_message
                where dest_hash = ? and sent_at is not null order by id desc limit 1""", rs -> rs.next()
                ? Map.<String, Object>of("id", rs.getLong(1), "customer", rs.getLong(2), "loan",
                        rs.getObject(3) == null ? 0L : rs.getLong(3), "params", rs.getString(4)) : null, crypto.hash(from));
        Long customerId = last != null ? (Long) last.get("customer") : single(customers.idsByMobile(from));
        Long loanId = last != null && (Long) last.get("loan") != 0L ? (Long) last.get("loan") : null;
        Timestamp now = Timestamp.from(rules.now());
        if (customerId == null) {
            conversation(null, null, "IN", text, "UNKNOWN", "RULES", null, providerRef);
            reply(from, null, null, "We could not match this number to a loan with us. Please contact your branch.");
            return Map.of("intent", "UNKNOWN", "matched", false);
        }
        rules.ensurePreference(customerId);
        jdbc.update("update com_preference set wa_session_until = ? where customer_id = ?",
                Timestamp.from(rules.now().plus(Duration.ofHours(24))), customerId); // 24 h customer-service window opens
        if (last != null) {
            jdbc.update("update com_message set status = 'REPLIED', reply = ? where id = ?",
                    trim(PiiLogMasker.mask(text), 500), last.get("id"));
        }
        var pref = rules.preference(customerId);
        AiResult<JsonNode> r = ai.run(AiFeature.WHATSAPP_BOT, new AiContext("COM_CUSTOMER", customerId, null, null, "WHATSAPP",
                pref.aiConsent()), Map.of("text", text), JsonNode.class);
        CustomerIntents.Reading reading;
        String handledBy;
        if (r.status() == AiResult.Status.BLOCKED_INPUT) {
            reading = new CustomerIntents.Reading(Intent.HUMAN, null, null);
            handledBy = "GUARD";
        } else if (r.isApplied() && !"UNKNOWN".equals(r.value().path("intent").asText("UNKNOWN"))) {
            JsonNode v = r.value();
            reading = new CustomerIntents.Reading(Intent.valueOf(v.path("intent").asText()),
                    v.hasNonNull("ptpDate") ? LocalDate.parse(v.path("ptpDate").asText()) : null,
                    v.hasNonNull("ptpAmount") ? new BigDecimal(v.path("ptpAmount").asText()) : null);
            handledBy = "AI";
        } else {
            reading = CustomerIntents.read(text);
            handledBy = "RULES";
        }
        conversation(customerId, loanId, "IN", text, reading.intent().name(), handledBy, r.inferenceId(), providerRef);
        String answer = act(reading, text, customerId, loanId, last == null ? null : (String) last.get("params"));
        reply(from, customerId, loanId, answer);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("intent", reading.intent().name());
        out.put("handledBy", handledBy);
        out.put("reply", answer);
        out.put("at", now.toInstant().toString());
        return out;
    }

    private String act(CustomerIntents.Reading r, String text, Long customerId, Long loanId, String lastParams) {
        String grievance = "Grievance officer: " + rules.grievance() + ".";
        switch (r.intent()) {
            case HUMAN -> {
                if (loanId != null) {
                    actions.pause(loanId, "HUMAN_REQUESTED", "Customer asked for a person on WhatsApp", businessDate.today().plusDays(7), null);
                }
                events.publishEvent(new HumanContactRequested(loanId, customerId, "WHATSAPP", "Customer asked to talk to a person"));
                return "Thank you. A bank officer will call you between 8 AM and 7 PM. Automated reminders are paused meanwhile.";
            }
            case STOP_CALLS -> {
                actions.updatePreferences(customerId, new PreferenceChange(null, null, null, true, null, null, null), null);
                return "Automated calls from " + rules.bankName() + " are stopped. " + grievance;
            }
            case STOP_WHATSAPP -> {
                actions.updatePreferences(customerId, new PreferenceChange(null, false, null, null, null, null, null), null);
                return "You will not receive WhatsApp messages from " + rules.bankName() + " any more. Important alerts will come by SMS.";
            }
            case DISPUTE, COMPLAINT -> {
                if (loanId == null) {
                    return "Please contact your branch so that we can record this. " + grievance;
                }
                String reason = r.intent().name();
                actions.pause(loanId, reason, "Raised on WhatsApp: " + trim(PiiLogMasker.mask(text), 400), null, null);
                return "We have recorded your " + reason.toLowerCase(java.util.Locale.ROOT)
                        + " and paused automated reminders while it is reviewed. " + grievance;
            }
            case PROMISE -> {
                LocalDate today = businessDate.today();
                if (loanId == null || r.ptpDate() == null || r.ptpAmount() == null || r.ptpAmount().signum() <= 0
                        || r.ptpDate().isBefore(today) || r.ptpDate().isAfter(today.plusDays(PTP_MAX_DAYS))) {
                    return "Please send PROMISE <dd-mm-yyyy> <amount>, with a date within the next " + PTP_MAX_DAYS + " days.";
                }
                events.publishEvent(new PromiseToPayCaptured(loanId, r.ptpDate(), r.ptpAmount(), "WHATSAPP", null));
                return "Thank you. We have noted your promise to pay Rs " + r.ptpAmount().toPlainString() + " on " + r.ptpDate() + ".";
            }
            case PAY -> {
                return payLink(loanId, lastParams);
            }
            default -> {
                return "Reply PAY for a UPI payment link, PROMISE <date> <amount> to tell us when you will pay, AGENT to talk to a "
                        + "person, STOP CALLS to stop automated calls, or DISPUTE if you disagree with the amount.";
            }
        }
    }

    private String payLink(Long loanId, String lastParams) {
        JsonNode p = lastParams == null ? json.createObjectNode() : read(lastParams);
        BigDecimal amount = p.hasNonNull("payAmount") ? new BigDecimal(p.path("payAmount").asText()) : BigDecimal.ZERO;
        if (loanId == null || amount.signum() <= 0 || !paymentLinks.available()) {
            return "Please pay at your branch or through net banking.";
        }
        LocalDate expires = businessDate.today().plusDays(3);
        var link = paymentLinks.create(p.path("loanNo").asText(), amount, expires, "WA-" + loanId);
        jdbc.update("""
                insert into com_payment_link (link_id, loan_account_id, loan_no, amount, url, status, expires_on)
                values (?, ?, ?, ?, ?, 'ACTIVE', ?)""", link.linkId(), loanId, p.path("loanNo").asText(), amount, link.url(), expires);
        return "Pay Rs " + amount.toPlainString() + " by UPI: " + link.url();
    }

    /** Inside the 24-hour window opened by the customer's own message, free text is allowed. */
    private void reply(String to, Long customerId, Long loanId, String text) {
        Long id = conversation(customerId, loanId, "OUT", text, null, "BOT", null, null);
        String ref = whatsApp.sendSessionText(to, text, "CONV-" + id);
        jdbc.update("update com_conversation set provider_ref = ? where id = ?", ref, id);
    }

    private Long conversation(Long customerId, Long loanId, String dir, String text, String intent, String handledBy, Long inference,
            String providerRef) {
        return jdbc.queryForObject("""
                insert into com_conversation (customer_id, loan_account_id, channel, direction, text_masked, intent, handled_by,
                  ai_inference_id, provider_ref, at) values (?, ?, 'WHATSAPP', ?, ?, ?, ?, ?, ?, ?) returning id""", Long.class,
                customerId, loanId, dir, trim(PiiLogMasker.mask(text), 1000), intent, handledBy, inference, providerRef,
                Timestamp.from(rules.now()));
    }

    // ------------------------------------------------------------------ voice bot

    /**
     * Provider callback when a bot call ends: {"callId","status":"COMPLETED|FAILED|NO_ANSWER","outcome","durationSec",
     * "ptpDate","ptpAmount","recordingKey","transcriptKey","transcript","sentiment","disclosureSpoken"}.
     * The transcript text is checked for recovery conduct and not stored (only its key).
     */
    @Transactional
    public Map<String, Object> voiceCallback(String rawBody, String signature) {
        if (!voice.verifyCallback(rawBody, signature)) {
            throw new BusinessException("COM-110", "Invalid webhook signature");
        }
        JsonNode b = read(rawBody);
        Map<String, Object> call = jdbc.query("""
                select id, loan_account_id, customer_id, message_id, status, start_at from com_call where provider_call_id = ? for update""",
                rs -> rs.next() ? Map.<String, Object>of("id", rs.getLong(1), "loan", rs.getLong(2), "customer", rs.getLong(3),
                        "message", rs.getLong(4), "status", rs.getString(5), "start", rs.getTimestamp(6)) : null,
                b.path("callId").asText());
        if (call == null) {
            throw new NotFoundException("COM-404", "Unknown call");
        }
        if (!"PLACED".equals(call.get("status"))) {
            return Map.of("duplicate", true);
        }
        Long callId = (Long) call.get("id");
        Long loanId = (Long) call.get("loan");
        Long customerId = (Long) call.get("customer");
        String outcome = b.path("outcome").asText(b.path("status").asText());
        Set<String> flags = new LinkedHashSet<>(RecoveryConduct.violations(b.path("transcript").asText(null)));
        boolean disclosureMissing = b.has("disclosureSpoken") && !b.path("disclosureSpoken").asBoolean();
        if (disclosureMissing) {
            flags.add("automated-call disclosure not spoken");
        }
        if (b.hasNonNull("transcript")) {
            var r = ai.run(AiFeature.CALL_MONITORING, AiContext.of("COM_CALL", callId, null, null),
                    Map.of("transcript", b.path("transcript").asText(), "disclosureMissing", disclosureMissing), JsonNode.class);
            if (r.isApplied()) {
                r.value().path("flags").forEach(f -> flags.add(f.asText()));
            }
        }
        LocalDate ptpDate = b.hasNonNull("ptpDate") ? LocalDate.parse(b.path("ptpDate").asText()) : null;
        BigDecimal ptpAmount = b.hasNonNull("ptpAmount") ? new BigDecimal(b.path("ptpAmount").asText()) : null;
        Timestamp start = (Timestamp) call.get("start");
        jdbc.update("""
                update com_call set status = ?, end_at = ?, outcome = ?, ptp_date = ?, ptp_amount = ?, recording_key = ?,
                  transcript_key = ?, sentiment = ?, compliance_flags = ? where id = ?""",
                "FAILED".equals(b.path("status").asText()) ? "FAILED" : "COMPLETED",
                Timestamp.from(start.toInstant().plusSeconds(b.path("durationSec").asLong(0))), outcome, ptpDate, ptpAmount,
                b.path("recordingKey").asText(null), b.path("transcriptKey").asText(null), b.path("sentiment").asText(null),
                flags.isEmpty() ? null : trim(String.join("; ", flags), 300), callId);
        jdbc.update("update com_message set status = ?, delivered_at = ? where id = ? and status = 'SENT'",
                "COMPLETED".equals(b.path("status").asText()) ? "DELIVERED" : "SENT", Timestamp.from(rules.now()), call.get("message"));
        if (!flags.isEmpty()) {
            audit.recordSecurityEvent("COM_CALL", callId, "CONDUCT_FLAG", Map.of("flags", new ArrayList<>(flags)));
            notifications.alertOps("Call conduct flag", "Bot call " + callId + " on loan " + loanId + ": " + String.join("; ", flags));
        }
        LocalDate today = businessDate.today();
        switch (outcome) {
            case "PTP" -> {
                if (ptpDate != null && ptpAmount != null && ptpAmount.signum() > 0 && !ptpDate.isBefore(today)
                        && !ptpDate.isAfter(today.plusDays(PTP_MAX_DAYS))) {
                    events.publishEvent(new PromiseToPayCaptured(loanId, ptpDate, ptpAmount, "VOICE_BOT", callId));
                }
            }
            case "HUMAN_REQUESTED" -> {
                actions.pause(loanId, "HUMAN_REQUESTED", "Customer asked for a person on a bot call", today.plusDays(7), null);
                events.publishEvent(new HumanContactRequested(loanId, customerId, "VOICE_BOT", "Customer asked to talk to a person"));
            }
            case "STOP_CALLS" -> actions.updatePreferences(customerId,
                    new PreferenceChange(null, null, null, true, null, null, null), null);
            case "DISPUTE", "COMPLAINT" -> actions.pause(loanId, outcome, "Raised on a bot call " + callId, null, null);
            case "WRONG_NUMBER" -> events.publishEvent(new HumanContactRequested(loanId, customerId, "VOICE_BOT",
                    "Wrong number reported on a bot call - verify the borrower's contact details"));
            default -> {
                // ANSWERED / NO_ANSWER / BUSY: nothing more to do; the journey continues
            }
        }
        return Map.of("callId", callId, "outcome", outcome, "flags", new ArrayList<>(flags));
    }

    // ------------------------------------------------------------------ e-mail unsubscribe

    @Transactional
    public boolean unsubscribe(Long customerId, String token) {
        String expected = dispatcher.unsubscribeToken(customerId);
        if (token == null || !MessageDigest.isEqual(expected.getBytes(java.nio.charset.StandardCharsets.UTF_8),
                token.getBytes(java.nio.charset.StandardCharsets.UTF_8))) {
            return false;
        }
        actions.updatePreferences(customerId, new PreferenceChange(null, null, null, null, true, null, null), null);
        return true;
    }

    // ------------------------------------------------------------------ helpers

    private static Long single(List<Long> ids) {
        return ids.size() == 1 ? ids.get(0) : null;
    }

    private JsonNode read(String s) {
        try {
            return json.readTree(s);
        } catch (Exception e) {
            throw new BusinessException("COM-111", "Malformed webhook body");
        }
    }

    private static String trim(String s, int max) {
        return s == null ? null : s.substring(0, Math.min(s.length(), max));
    }
}
