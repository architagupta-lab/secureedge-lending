package in.secureedge.lending.platform.integration.client.outbox;

import in.secureedge.lending.platform.integration.api.OutboxApi;
import in.secureedge.lending.platform.integration.api.OutboxHandler;
import in.secureedge.lending.platform.integration.model.OutboxMessage;
import in.secureedge.lending.platform.integration.repository.OutboxRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Outbox writer + dispatcher. Each message is processed in its own transaction: the handler's business
 * update and the DONE status commit together; on failure the attempt is recorded and retried with
 * exponential backoff (5s, 10s, 20s ... max 5 attempts by default).
 */
@Service
class OutboxService implements OutboxApi {

    private static final Logger log = LoggerFactory.getLogger(OutboxService.class);
    private static final int MAX_ATTEMPTS = 5;

    private final OutboxRepository outbox;
    private final in.secureedge.lending.platform.batch.api.BusinessDateService businessDate;
    private final Map<String, OutboxHandler> handlers;
    /** Outer: locks the row (FOR UPDATE SKIP LOCKED) and records the outcome. */
    private final TransactionTemplate tx;
    /** Handler work in its own transaction: a failure rolls back only the handler, never the attempt count. */
    private final TransactionTemplate handlerTx;

    OutboxService(OutboxRepository outbox, List<OutboxHandler> handlers,
            org.springframework.transaction.PlatformTransactionManager txManager,
            in.secureedge.lending.platform.batch.api.BusinessDateService businessDate) {
        this.outbox = outbox;
        this.businessDate = businessDate;
        this.handlers = handlers.stream().collect(Collectors.toMap(OutboxHandler::eventType, Function.identity()));
        this.tx = new TransactionTemplate(txManager);
        this.handlerTx = new TransactionTemplate(txManager);
        this.handlerTx.setPropagationBehavior(TransactionTemplate.PROPAGATION_REQUIRES_NEW);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Long enqueue(String eventType, String aggregateType, Long aggregateId, String payloadJson) {
        if (!handlers.containsKey(eventType)) {
            throw new IllegalStateException("No outbox handler for " + eventType);
        }
        return outbox.save(new OutboxMessage(eventType, aggregateType, aggregateId, payloadJson, Instant.now())).getId();
    }

    @Scheduled(fixedDelayString = "${secureedge.outbox.poll-interval:2s}", initialDelayString = "5s")
    void scheduledDispatch() {
        try {
            dispatchDue();
        } catch (RuntimeException e) {
            log.error("Outbox dispatch failed", e);
        }
    }

    @Override
    public int dispatchDue() {
        if (businessDate.isLocked()) {
            return 0; // EOD holds the day: no CBS postings until the date rolls (Blueprint 13.1 #1)
        }
        int processed = 0;
        while (true) {
            Integer n = tx.execute(status -> {
                List<Long> ids = outbox.lockDue(Instant.now());
                if (ids.isEmpty()) {
                    return 0;
                }
                Long id = ids.get(0);
                processOne(outbox.findById(id).orElseThrow());
                return 1;
            });
            if (n == null || n == 0) {
                return processed;
            }
            processed++;
        }
    }

    /**
     * Runs inside the locking transaction (so no other node picks the row). The handler commits in its own
     * transaction; delivery is therefore AT-LEAST-ONCE and handlers must be idempotent.
     */
    private void processOne(OutboxMessage m) {
        OutboxHandler h = handlers.get(m.getEventType());
        Instant now = Instant.now();
        try {
            handlerTx.executeWithoutResult(inner -> h.handle(m.getAggregateId(), m.getPayload(), m.getAttempts() + 1));
            m.done(now);
        } catch (RuntimeException e) {
            log.warn("Outbox {} #{} attempt {} failed: {}", m.getEventType(), m.getId(), m.getAttempts() + 1, e.toString());
            Duration backoff = Duration.ofSeconds(5L << Math.min(m.getAttempts(), 6));
            m.failedAttempt(e.getClass().getSimpleName() + ": " + e.getMessage(), now.plus(backoff), MAX_ATTEMPTS);
            if ("FAILED".equals(m.getStatus())) {
                handlerTx.executeWithoutResult(inner -> h.onGiveUp(m.getAggregateId(), m.getPayload(), m.getLastError()));
            }
        }
    }
}
