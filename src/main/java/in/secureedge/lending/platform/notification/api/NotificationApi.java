package in.secureedge.lending.platform.notification.api;

import java.util.Map;
import java.util.Set;

public interface NotificationApi {

    /**
     * Sends an SMS from an approved template. {@code sensitiveKeys} are params masked in the stored
     * payload (e.g. "otp"). @return the provider message id
     */
    String sendSms(String mobile, String templateCode, Map<String, String> params, java.util.Set<String> sensitiveKeys,
            String referenceId);

    /**
     * {@link #sendSms(String, String, Map, Set, String)} in the customer's language (task 36): the Hindi template
     * (sms_hi.properties, its own DLT id) when {@code language} is {@code hi} and one exists, else English.
     */
    String sendSms(String mobile, String templateCode, Map<String, String> params, Set<String> sensitiveKeys,
            String referenceId, String language);

    /** The template text in a language (falls back to English), params filled in. */
    String renderSms(String templateCode, Map<String, String> params, String language);

    /** True when an approved (DLT-registered) SMS template with this code exists. */
    boolean hasSmsTemplate(String templateCode);

    /** The template text with the params filled in (no sending), e.g. for a communication timeline. */
    String renderSms(String templateCode, Map<String, String> params);

    /**
     * Queues a customer SMS for the next permitted window (08:00-19:00 IST, Blueprint 16.5); idempotent on referenceId.
     * EOD jobs use this - they run at night, when customers must not be messaged.
     */
    void queueSms(String mobile, String templateCode, Map<String, String> params, Set<String> sensitiveKeys, String referenceId);

    /** Sends queued SMS if the window is open. @return number sent */
    int dispatchQueued();

    /** Operational alert (EOD failure etc.) to the configured ops mobiles and e-mails - any time of day. */
    void alertOps(String subject, String text);
}
