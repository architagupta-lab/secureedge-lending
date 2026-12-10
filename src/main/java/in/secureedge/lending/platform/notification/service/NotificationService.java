package in.secureedge.lending.platform.notification.service;

import in.secureedge.lending.platform.notification.repository.NotificationJdbcRepository;
import in.secureedge.lending.platform.common.util.Masking;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import in.secureedge.lending.platform.batch.api.EodFailedEvent;
import in.secureedge.lending.platform.common.util.PiiCrypto;
import in.secureedge.lending.platform.integration.api.EmailPort;
import in.secureedge.lending.platform.integration.api.SmsPort;
import in.secureedge.lending.platform.notification.api.NotificationApi;
import in.secureedge.lending.platform.notification.model.Notification;
import in.secureedge.lending.platform.notification.repository.NotificationRepository;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.time.Clock;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.event.EventListener;
import org.springframework.core.io.ClassPathResource;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Template-based messaging. Templates: templates/notifications/sms_en.properties as
 * {@code CODE.text} (placeholders {name}) and {@code CODE.dlt} (DLT template id, mandatory in India).
 * Hindi (task 36): sms_hi.properties, same codes, each with its own DLT id (DLT registers every language separately);
 * a code missing in Hindi is sent in English.
 */
@Service
class NotificationService implements NotificationApi {

    private static final Logger log = LoggerFactory.getLogger(NotificationService.class);
    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");

    private final SmsPort sms;
    private final EmailPort email;
    private final NotificationRepository notifications;
    private final NotificationJdbcRepository notificationJdbcRepository;
    private final PiiCrypto crypto;
    private final ObjectMapper json;
    private final Clock clock;
    private final Properties templates = new Properties();
    private final Properties hindi = new Properties();

    @Value("${secureedge.notification.window-start:08:00}")
    private LocalTime windowStart;

    @Value("${secureedge.notification.window-end:19:00}")
    private LocalTime windowEnd;

    @Value("${secureedge.alerts.sms-mobiles:}")
    private String alertMobiles;

    @Value("${secureedge.alerts.emails:}")
    private String alertEmails;

    NotificationService(SmsPort sms, EmailPort email, NotificationRepository notifications, NotificationJdbcRepository notificationJdbcRepository,
            PiiCrypto crypto,
            ObjectMapper json, Clock clock) {
        this.sms = sms;
        this.email = email;
        this.notifications = notifications;
        this.notificationJdbcRepository = notificationJdbcRepository;
        this.crypto = crypto;
        this.json = json;
        this.clock = clock;
        load("templates/notifications/sms_en.properties", templates);
        load("templates/notifications/sms_hi.properties", hindi);
    }

    private static void load(String resource, Properties into) {
        try (var r = new InputStreamReader(new ClassPathResource(resource).getInputStream(), StandardCharsets.UTF_8)) {
            into.load(r);
        } catch (IOException e) {
            throw new UncheckedIOException("Missing SMS templates " + resource, e);
        }
    }

    /** Hindi when asked for and both its text and DLT id exist; otherwise the English template set. */
    private Properties templatesFor(String templateCode, String language) {
        boolean hi = "hi".equals(language) && hindi.getProperty(templateCode + ".text") != null
                && hindi.getProperty(templateCode + ".dlt") != null;
        return hi ? hindi : templates;
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public String sendSms(String mobile, String templateCode, Map<String, String> params, Set<String> sensitiveKeys,
            String referenceId) {
        return send(templates, mobile, templateCode, params, sensitiveKeys, referenceId);
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public String sendSms(String mobile, String templateCode, Map<String, String> params, Set<String> sensitiveKeys,
            String referenceId, String language) {
        return send(templatesFor(templateCode, language), mobile, templateCode, params, sensitiveKeys, referenceId);
    }

    @Override
    public String renderSms(String templateCode, Map<String, String> params, String language) {
        return fill(templatesFor(templateCode, language).getProperty(templateCode + ".text"), templateCode, params);
    }

    @Override
    public boolean hasSmsTemplate(String templateCode) {
        return templates.getProperty(templateCode + ".text") != null && templates.getProperty(templateCode + ".dlt") != null;
    }

    @Override
    public String renderSms(String templateCode, Map<String, String> params) {
        return fill(templates.getProperty(templateCode + ".text"), templateCode, params);
    }

    private static String fill(String text, String templateCode, Map<String, String> params) {
        if (text == null) {
            throw new IllegalStateException("No approved SMS template " + templateCode);
        }
        for (var e : params.entrySet()) {
            text = text.replace("{" + e.getKey() + "}", e.getValue());
        }
        return text;
    }

    private String send(Properties set, String mobile, String templateCode, Map<String, String> params,
            Set<String> sensitiveKeys, String referenceId) {
        String text = set.getProperty(templateCode + ".text");
        String dlt = set.getProperty(templateCode + ".dlt");
        if (text == null || dlt == null) {
            throw new IllegalStateException("No approved SMS template " + templateCode);
        }
        String rendered = text;
        String stored = text;
        for (var e : params.entrySet()) {
            rendered = rendered.replace("{" + e.getKey() + "}", e.getValue());
            stored = stored.replace("{" + e.getKey() + "}", sensitiveKeys.contains(e.getKey()) ? "******" : e.getValue());
        }
        String providerRef = sms.send(mobile, dlt, rendered, referenceId);
        notifications.save(new Notification("SMS", templateCode, Masking.last4(mobile), stored, "SENT", providerRef,
                referenceId, Instant.now()));
        return providerRef;
    }

    // ------------------------------------------------------------------ queued customer SMS (window-bound)

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void queueSms(String mobile, String templateCode, Map<String, String> params, Set<String> sensitiveKeys,
            String referenceId) {
        if (templates.getProperty(templateCode + ".dlt") == null) {
            throw new IllegalStateException("No approved SMS template " + templateCode);
        }
        notificationJdbcRepository.upsertSmsQueue(crypto.encrypt(mobile), templateCode, write(params), String.join(",", sensitiveKeys), referenceId);
    }

    @Override
    @Transactional
    public int dispatchQueued() {
        if (!inWindow()) {
            return 0;
        }
        int sent = 0;
        for (Map<String, Object> q : notificationJdbcRepository.lockQueuedSms()) {
            Long id = ((Number) q.get("id")).longValue();
            try {
                Map<String, String> params = json.readValue((String) q.get("params"), new TypeReference<Map<String, String>>() { });
                String keys = (String) q.get("sensitive_keys");
                Set<String> sensitive = keys == null || keys.isBlank() ? Set.of() : Set.of(keys.split(","));
                send(templates, crypto.decrypt((String) q.get("mobile_enc")), (String) q.get("template_code"), params, sensitive,
                        (String) q.get("reference_id"));
                notificationJdbcRepository.markSmsQueueSent(id);
                sent++;
            } catch (Exception e) {
                int attempts = ((Number) q.get("attempts")).intValue() + 1;
                notificationJdbcRepository.updateSmsStatus(attempts >= 3 ? "FAILED" : "QUEUED", attempts, e.getClass().getSimpleName(), id);
                log.warn("Queued SMS {} failed (attempt {}): {}", q.get("reference_id"), attempts, e.getMessage());
            }
        }
        return sent;
    }

    @Scheduled(cron = "${secureedge.notification.dispatch-cron:0 */15 * * * *}", zone = "Asia/Kolkata")
    void scheduledDispatch() {
        try {
            dispatchQueued();
        } catch (RuntimeException e) {
            log.error("SMS queue dispatch failed", e);
        }
    }

    private boolean inWindow() {
        LocalTime t = clock.instant().atZone(IST).toLocalTime();
        return !t.isBefore(windowStart) && t.isBefore(windowEnd);
    }

    // ------------------------------------------------------------------ operational alerts (any time)

    @EventListener
    void onEodFailed(EodFailedEvent e) {
        alertOps("EOD failure " + e.businessDate(), e.summary());
    }

    @Override
    public void alertOps(String subject, String text) {
        log.error("OPS ALERT [{}] {}", subject, text);
        String dlt = templates.getProperty("OPS_ALERT.dlt");
        String body = templates.getProperty("OPS_ALERT.text").replace("{text}", subject + ": " + text);
        String ref = "ALERT-" + clock.instant().toEpochMilli();
        for (String m : list(alertMobiles)) {
            try {
                sms.send(m, dlt, body, ref);
            } catch (RuntimeException ex) {
                log.error("Alert SMS to {} failed", Masking.last4(m), ex);
            }
        }
        for (String to : list(alertEmails)) {
            try {
                email.send(to, "[SecureEdge Lending] " + subject, text, ref);
            } catch (RuntimeException ex) {
                log.error("Alert e-mail failed", ex);
            }
        }
    }

    private static List<String> list(String csv) {
        return csv == null || csv.isBlank() ? List.of() : Arrays.stream(csv.split(",")).map(String::trim).filter(x -> !x.isEmpty()).toList();
    }

    private String write(Object o) {
        try {
            return json.writeValueAsString(o);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
