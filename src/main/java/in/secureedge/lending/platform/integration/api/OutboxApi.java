package in.secureedge.lending.platform.integration.api;

/**
 * Transactional outbox (Blueprint 11.1): enqueue a side-effect call inside the business transaction; a
 * dispatcher sends it after commit, retrying with backoff. Payloads must not contain PII - pass ids.
 */
public interface OutboxApi {

    /** Must be called inside a transaction. @return outbox id */
    Long enqueue(String eventType, String aggregateType, Long aggregateId, String payloadJson);

    /** Sends due messages now (normally done by the scheduled dispatcher). @return number processed */
    int dispatchDue();
}
