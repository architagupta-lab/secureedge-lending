package in.secureedge.lending.platform.integration.api;

/** Transactional SMS (TRAI DLT-registered templates, Blueprint 11 / 16.5). */
public interface SmsPort {

    /** @return provider message id; text must already be rendered from an approved template */
    String send(String mobile, String dltTemplateId, String text, String referenceId);

    /** Final or interim delivery state reported by the gateway. */
    enum Delivery { DELIVERED, FAILED, PENDING, UNKNOWN }

    /** Delivery report of one sent SMS; {@code detail} is the gateway's own status text (for support). */
    record DeliveryReport(Delivery status, String detail) {
    }

    /** True when this gateway can report delivery (the mock cannot: nothing is polled). */
    default boolean tracksDelivery() {
        return false;
    }

    /** @param providerRef the id {@link #send} returned */
    default DeliveryReport deliveryStatus(String providerRef, String referenceId) {
        return new DeliveryReport(Delivery.UNKNOWN, null);
    }

    /** SMS credits left with the gateway, or null when not known (mock, gateway unreachable). */
    default Double balance() {
        return null;
    }
}
