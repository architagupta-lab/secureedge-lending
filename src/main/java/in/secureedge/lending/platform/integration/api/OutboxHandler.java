package in.secureedge.lending.platform.integration.api;

/**
 * Implemented by the module that owns a side effect (e.g. lms.disbursal for CBS_DISBURSE). Runs in its own
 * transaction; delivery is AT-LEAST-ONCE (a crash after the handler commits but before the outbox row is
 * marked DONE re-delivers), so implementations MUST be idempotent: check your own state first and pass a
 * stable reference to the external system (CBS de-duplicates on it). Throw to have the dispatcher retry.
 */
public interface OutboxHandler {

    String eventType();

    void handle(Long aggregateId, String payloadJson, int attempt);

    /** Called once when retries are exhausted (mark the business record failed, open a task ...). */
    void onGiveUp(Long aggregateId, String payloadJson, String lastError);
}
