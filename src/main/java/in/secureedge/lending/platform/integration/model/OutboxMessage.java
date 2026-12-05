package in.secureedge.lending.platform.integration.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.Getter;

/** int_outbox row (Blueprint 8.1). status PENDING -> DONE, or FAILED after the last retry. */
@Getter
@Entity
@Table(name = "int_outbox")
public class OutboxMessage {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "aggregate_type", nullable = false)
    private String aggregateType;

    @Column(name = "aggregate_id", nullable = false)
    private Long aggregateId;

    @Column(name = "event_type", nullable = false)
    private String eventType;

    @Column(nullable = false)
    private String payload;

    @Column(nullable = false)
    private String status;

    @Column(nullable = false)
    private int attempts;

    @Column(name = "next_attempt_at", nullable = false)
    private Instant nextAttemptAt;

    @Column(name = "last_error")
    private String lastError;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "done_at")
    private Instant doneAt;

    protected OutboxMessage() {
    }

    public OutboxMessage(String eventType, String aggregateType, Long aggregateId, String payload, Instant now) {
        this.eventType = eventType;
        this.aggregateType = aggregateType;
        this.aggregateId = aggregateId;
        this.payload = payload;
        this.status = "PENDING";
        this.nextAttemptAt = now;
        this.createdAt = now;
    }

    public void done(Instant now) {
        status = "DONE";
        attempts++;
        doneAt = now;
    }

    public void failedAttempt(String error, Instant next, int maxAttempts) {
        attempts++;
        lastError = error == null ? null : error.length() > 500 ? error.substring(0, 500) : error;
        if (attempts >= maxAttempts) {
            status = "FAILED";
        } else {
            nextAttemptAt = next;
        }
    }
}
