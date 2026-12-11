package in.secureedge.lending.platform.integration.client.email;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import in.secureedge.lending.platform.integration.api.EmailPort.Attachment;
import in.secureedge.lending.platform.integration.config.CircuitBreakerProperties;
import in.secureedge.lending.platform.integration.service.ApiCallLogger;
import in.secureedge.lending.platform.integration.service.ExternalCallGuard;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.mail.Multipart;
import jakarta.mail.Part;
import jakarta.mail.Session;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.time.Duration;
import java.util.Properties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;

/** Builds the real MIME message (from, to, subject, body, attachments) and logs without personal data. */
class SmtpEmailAdapterTest {

    private final JavaMailSender sender = mock(JavaMailSender.class);
    private final ApiCallLogger callLog = mock(ApiCallLogger.class);
    private SmtpEmailAdapter adapter;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        when(sender.createMimeMessage()).thenAnswer(i -> new MimeMessage(Session.getInstance(new Properties())));
        ObjectProvider<JavaMailSender> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(sender);
        adapter = new SmtpEmailAdapter(provider, callLog, "", "SecureEdge Lending", "noreply@secureedge.in");
    }

    @Test
    @SuppressWarnings("unchecked")
    void openCircuitFailsFastWithoutTouchingTheMailServer() {
        ObjectProvider<JavaMailSender> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(sender);
        ExternalCallGuard guard = new ExternalCallGuard(
                new CircuitBreakerProperties(true, 50, 2, 2, Duration.ofSeconds(30), 1), (MeterRegistry) null);
        SmtpEmailAdapter guarded = new SmtpEmailAdapter(provider, callLog, "", "SecureEdge Lending", "noreply@secureedge.in", guard);
        doThrow(new MailSendException("smtp down")).when(sender).send(any(MimeMessage.class));

        assertThatThrownBy(() -> guarded.send("a@example.com", "S", "B", "C-1")).hasMessageContaining("smtp down");
        assertThatThrownBy(() -> guarded.send("a@example.com", "S", "B", "C-2")).hasMessageContaining("smtp down");
        assertThatThrownBy(() -> guarded.send("a@example.com", "S", "B", "C-3")).hasMessageContaining("circuit open");
        verify(sender, times(2)).send(any(MimeMessage.class));
    }

    @Test
    void sendsPlainTextMailFromTheAccount() throws Exception {
        adapter.send("ravi.kumar@example.com", "Your loan LN1 is disbursed", "Dear Ravi, ...", "COM-1");
        ArgumentCaptor<MimeMessage> sent = ArgumentCaptor.forClass(MimeMessage.class);
        verify(sender).send(sent.capture());
        MimeMessage m = sent.getValue();
        InternetAddress from = (InternetAddress) m.getFrom()[0];
        assertThat(from.getAddress()).isEqualTo("noreply@secureedge.in");
        assertThat(from.getPersonal()).isEqualTo("SecureEdge Lending");
        assertThat(m.getAllRecipients()[0].toString()).isEqualTo("ravi.kumar@example.com");
        assertThat(m.getSubject()).isEqualTo("Your loan LN1 is disbursed");
        assertThat(m.getContent().toString()).contains("Dear Ravi");
        ArgumentCaptor<String> request = ArgumentCaptor.forClass(String.class);
        verify(callLog).log(eq("EMAIL"), eq("smtp/send"), eq("COM-1"), anyInt(), request.capture(), any(), eq(250),
                eq("SENT"), isNull(), anyLong());
        assertThat(request.getValue()).contains("r***@example.com").doesNotContain("ravi.kumar@").doesNotContain("Dear Ravi");
    }

    @Test
    void attachesFiles() throws Exception {
        byte[] pdf = "%PDF-1.4 noc".getBytes(StandardCharsets.US_ASCII);
        adapter.send("ravi@example.com", "Loan closed - NOC", "Please find the NOC attached.", "COM-2",
                List.of(new Attachment("NOC-LN1.pdf", "application/pdf", pdf)));
        ArgumentCaptor<MimeMessage> sent = ArgumentCaptor.forClass(MimeMessage.class);
        verify(sender).send(sent.capture());
        MimeMessage m = sent.getValue();
        m.saveChanges();
        Multipart mixed = (Multipart) m.getContent();
        boolean found = false;
        for (int i = 0; i < mixed.getCount(); i++) {
            Part p = mixed.getBodyPart(i);
            if (Part.ATTACHMENT.equalsIgnoreCase(p.getDisposition())) {
                assertThat(p.getFileName()).isEqualTo("NOC-LN1.pdf");
                assertThat(p.getContentType()).startsWith("application/pdf");
                found = true;
            }
        }
        assertThat(found).isTrue();
    }

    @Test
    void usesConfiguredFromAddressWhenSet() throws Exception {
        @SuppressWarnings("unchecked")
        ObjectProvider<JavaMailSender> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(sender);
        SmtpEmailAdapter custom = new SmtpEmailAdapter(provider, callLog, "alerts@secureedge.in", "Ops", "noreply@secureedge.in");
        custom.send("ops@example.com", "EOD failure", "details", "ALERT-1");
        ArgumentCaptor<MimeMessage> sent = ArgumentCaptor.forClass(MimeMessage.class);
        verify(sender).send(sent.capture());
        assertThat(((InternetAddress) sent.getValue().getFrom()[0]).getAddress()).isEqualTo("alerts@secureedge.in");
    }

    @Test
    void failureIsLoggedAndThrownSoTheCallerRetries() {
        doThrow(new MailSendException("535 Authentication failed")).when(sender).send(any(MimeMessage.class));
        assertThatThrownBy(() -> adapter.send("ravi@example.com", "S", "B", "COM-3"))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("535");
        verify(callLog).log(eq("EMAIL"), eq("smtp/send"), eq("COM-3"), anyInt(), any(), isNull(), isNull(), eq("ERROR"),
                any(), anyLong());
    }

    @Test
    void refusesToStartWithoutAnSmtpServer() {
        @SuppressWarnings("unchecked")
        ObjectProvider<JavaMailSender> none = mock(ObjectProvider.class);
        assertThatThrownBy(() -> new SmtpEmailAdapter(none, callLog, "", "X", "user@example.com"))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("spring.mail.host");
    }
}
