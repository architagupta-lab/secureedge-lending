package in.secureedge.lending.platform.integration.api;

/** Mobile-app push notifications (FCM / APNs through the bank's app backend). */
public interface PushPort {

    /** False when no provider is configured for this channel (mode "none"): journeys skip it or use the fallback. */
    default boolean available() {
        return true;
    }

    /** @return provider message id */
    String send(String deviceToken, String title, String body, String referenceId);
}
