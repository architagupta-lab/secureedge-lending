package in.secureedge.lending.platform.notification.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.Getter;

/** Sent message record (ntf_notification). Recipient masked; sensitive params masked in payload. */
@Getter
@Entity
@Table(name = "ntf_notification")
public class Notification {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String channel;

    @Column(name = "template_code", nullable = false)
    private String templateCode;

    @Column(nullable = false)
    private String recipient;

    @Column(nullable = false)
    private String payload;

    @Column(nullable = false)
    private String status;

    @Column(name = "provider_ref")
    private String providerRef;

    @Column(name = "reference_id")
    private String referenceId;

    @Column(name = "sent_at")
    private Instant sentAt;

    protected Notification() {
    }

    public Notification(String channel, String templateCode, String recipient, String payload, String status,
            String providerRef, String referenceId, Instant sentAt) {
        this.channel = channel;
        this.templateCode = templateCode;
        this.recipient = recipient;
        this.payload = payload;
        this.status = status;
        this.providerRef = providerRef;
        this.referenceId = referenceId;
        this.sentAt = sentAt;
    }
}
