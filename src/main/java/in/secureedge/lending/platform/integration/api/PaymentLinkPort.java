package in.secureedge.lending.platform.integration.api;

import java.math.BigDecimal;
import java.time.LocalDate;

/** UPI payment links / intents for reminders and bounce journeys (Blueprint 16.4: "UPI link"). */
public interface PaymentLinkPort {

    /** False when no provider is configured for this channel (mode "none"): journeys skip it or use the fallback. */
    default boolean available() {
        return true;
    }

    PaymentLink create(String loanNo, BigDecimal amount, LocalDate expiresOn, String referenceId);

    /** Verifies the payment-aggregator webhook signature. */
    boolean verifyCallback(String rawBody, String signatureHeader);

    record PaymentLink(String linkId, String url) {
    }
}
