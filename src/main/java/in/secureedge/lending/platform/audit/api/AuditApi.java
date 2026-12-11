package in.secureedge.lending.platform.audit.api;

/**
 * Records audit entries. Call from application-layer services inside the business transaction so
 * the audit row commits or rolls back together with the change it describes.
 */
public interface AuditApi {

    /**
     * @param entityType e.g. "LOS_APPLICATION"
     * @param entityId   primary key of the changed record
     * @param action     e.g. "CREATE", "SUBMIT", "APPROVE"
     * @param oldValue   object serialised to JSON (nullable)
     * @param newValue   object serialised to JSON (nullable)
     */
    void record(String entityType, Long entityId, String action, Object oldValue, Object newValue);

    /**
     * Security events that must be kept even though the action they describe is rejected and its
     * transaction rolls back (e.g. a blocked malware upload). Commits in its own transaction.
     */
    void recordSecurityEvent(String entityType, Long entityId, String action, Object detail);

    /** Login audit; written in its own transaction so failed logins are kept. */
    void recordLogin(Long userId, String username, LoginEvent event, String detail);

    enum LoginEvent { LOGIN, LOGOUT, FAILED, LOCKED, TOKEN_REFRESH, PASSWORD_CHANGED, SESSION_EVICTED, SESSION_TIMEOUT,
            TWO_FACTOR_SENT, TWO_FACTOR_FAILED, TWO_FACTOR_LOCKED }
}
