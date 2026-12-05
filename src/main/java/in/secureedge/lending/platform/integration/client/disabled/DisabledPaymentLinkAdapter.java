package in.secureedge.lending.platform.integration.client.disabled;

import in.secureedge.lending.platform.integration.api.PaymentLinkPort;
import java.math.BigDecimal;
import java.time.LocalDate;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** No payment aggregator configured: messages say "pay at your branch" instead of a link. */
@Component
@ConditionalOnProperty(prefix = "secureedge.integration.payment-link", name = "mode", havingValue = "none")
class DisabledPaymentLinkAdapter implements PaymentLinkPort {

    @Override
    public boolean available() {
        return false;
    }

    @Override
    public PaymentLink create(String loanNo, BigDecimal amount, LocalDate expiresOn, String referenceId) {
        throw new IllegalStateException("Payment links are not configured");
    }

    @Override
    public boolean verifyCallback(String rawBody, String signatureHeader) {
        return false;
    }
}
