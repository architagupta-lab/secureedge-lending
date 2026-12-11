package in.secureedge.lending.platform.integration.client.email;

import in.secureedge.lending.platform.common.util.Masking;
import in.secureedge.lending.platform.integration.api.EmailPort;
import in.secureedge.lending.platform.integration.service.ExternalCallGuard;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import in.secureedge.lending.platform.integration.service.ApiCallLogger;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Component;

/**
 * Sends e-mail through an SMTP server (Gmail / Google Workspace, Office 365, Zoho, SES, the bank's relay).
 *
 * <p>Active when {@code secureedge.integration.email.mode=smtp}. The server comes from the standard
 * {@code spring.mail.*} settings (host, port, username, password; STARTTLS on 587). Plain-text body, optional
 * attachments (NOC, KFS copy). One attempt per call: a failure throws, so the caller's own retry applies
 * (the communication dispatcher re-queues the message; ops alerts log the failure). Each send is written to
 * {@code int_api_log} with the recipient masked and no body.
 */
@Component
@ConditionalOnProperty(prefix = "secureedge.integration.email", name = "mode", havingValue = "smtp")
public class SmtpEmailAdapter implements EmailPort {

    private static final Logger log = LoggerFactory.getLogger(SmtpEmailAdapter.class);
    private static final String SYSTEM = "EMAIL";

    private final JavaMailSender mail;
    private final ApiCallLogger callLog;
    private final String from;
    private final String fromName;
    private final ExternalCallGuard guard;

    SmtpEmailAdapter(ObjectProvider<JavaMailSender> mail, ApiCallLogger callLog, String from, String fromName, String username) {
        this(mail, callLog, from, fromName, username, ExternalCallGuard.defaults());
    }

    @Autowired
    SmtpEmailAdapter(ObjectProvider<JavaMailSender> mail, ApiCallLogger callLog,
            @Value("${secureedge.integration.email.from:}") String from,
            @Value("${secureedge.integration.email.from-name:SecureEdge Lending}") String fromName,
            @Value("${spring.mail.username:}") String username, ExternalCallGuard guard) {
        this.mail = mail.getIfAvailable();
        if (this.mail == null) {
            throw new IllegalStateException("EMAIL_MODE=smtp needs spring.mail.host (and username/password)");
        }
        this.from = from == null || from.isBlank() ? username : from;
        if (this.from == null || this.from.isBlank()) {
            throw new IllegalStateException("EMAIL_MODE=smtp needs secureedge.integration.email.from or spring.mail.username");
        }
        this.callLog = callLog;
        this.fromName = fromName;
        this.guard = guard;
    }

    @Override
    public String send(String to, String subject, String body, String referenceId) {
        return send(to, subject, body, referenceId, List.of());
    }

    @Override
    public String send(String to, String subject, String body, String referenceId, List<Attachment> attachments) {
        long start = System.nanoTime();
        String request = "{\"to\":\"" + Masking.email(to) + "\",\"subject\":\"" + safe(subject) + "\",\"attachments\":"
                + attachments.size() + "}";
        try {
            MimeMessage message = mail.createMimeMessage();
            MimeMessageHelper h = new MimeMessageHelper(message, !attachments.isEmpty(), StandardCharsets.UTF_8.name());
            h.setFrom(new InternetAddress(from, fromName, StandardCharsets.UTF_8.name()));
            h.setTo(to);
            h.setSubject(subject);
            h.setText(body, false);
            for (Attachment a : attachments) {
                h.addAttachment(a.fileName(), new ByteArrayResource(a.content()), a.contentType());
            }
            send(message);
            String id = message.getMessageID();
            callLog.log(SYSTEM, "smtp/send", referenceId, 1, request, "{\"messageId\":\"" + safe(id) + "\"}", 250, "SENT",
                    null, elapsed(start));
            return id;
        } catch (Exception e) {
            callLog.log(SYSTEM, "smtp/send", referenceId, 1, request, null, null, "ERROR",
                    e.getClass().getSimpleName() + ": " + e.getMessage(), elapsed(start));
            log.warn("E-mail {} to {} failed: {}", referenceId, Masking.email(to), e.toString());
            throw new IllegalStateException("E-mail could not be sent: " + e.getMessage(), e);
        }
    }

    /** The SMTP call itself is guarded: while the breaker is open the send fails at once and the dispatcher re-queues the message. */
    private void send(MimeMessage message) {
        CircuitBreaker breaker = guard.breaker(SYSTEM);
        if (!guard.permit(breaker)) {
            throw new IllegalStateException("E-mail service paused after repeated failures (circuit open)");
        }
        long start = System.nanoTime();
        try {
            mail.send(message);
            guard.success(breaker, System.nanoTime() - start);
        } catch (RuntimeException e) {
            guard.failure(breaker, System.nanoTime() - start, e);
            throw e;
        }
    }

    private static String safe(String s) {
        return s == null ? "" : s.replace("\\", "/").replace("\"", "'");
    }

    private static long elapsed(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000;
    }
}
