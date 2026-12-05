package in.secureedge.lending.platform.integration.client.paymentlink;

import in.secureedge.lending.platform.integration.api.PaymentLinkPort;
import in.secureedge.lending.platform.integration.client.HmacSigner;
import java.math.BigDecimal;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Development UPI link generator (upi://pay intent to the bank's collection VPA). */
@Component
@ConditionalOnProperty(prefix = "secureedge.integration.payment-link", name = "mode", havingValue = "mock", matchIfMissing = true)
public class MockPaymentLinkAdapter implements PaymentLinkPort {

    private final HmacSigner signer;
    private final String vpa;

    MockPaymentLinkAdapter(@Value("${secureedge.integration.payment-link.callback-secret:dev-paylink-callback-secret}") String secret,
            @Value("${secureedge.integration.payment-link.vpa:loans@secureedge}") String vpa) {
        this.signer = new HmacSigner(secret);
        this.vpa = vpa;
    }

    @Override
    public PaymentLink create(String loanNo, BigDecimal amount, LocalDate expiresOn, String referenceId) {
        String id = "PL" + UUID.randomUUID().toString().replace("-", "").substring(0, 16).toUpperCase(java.util.Locale.ROOT);
        String url = "upi://pay?pa=" + vpa + "&am=" + amount.toPlainString() + "&tr=" + id + "&tn="
                + URLEncoder.encode("EMI " + loanNo, StandardCharsets.UTF_8);
        return new PaymentLink(id, url);
    }

    @Override
    public boolean verifyCallback(String rawBody, String signatureHeader) {
        return signer.verify(rawBody, signatureHeader);
    }

    public String sign(String rawBody) {
        return signer.sign(rawBody);
    }
}
