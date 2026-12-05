package in.secureedge.lending.platform.integration.client.esign;

import in.secureedge.lending.platform.integration.api.EsignPort;
import in.secureedge.lending.platform.integration.service.ApiCallLogger;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Development eSign ASP. Callbacks are signed with HMAC-SHA256 over the raw body using a shared
 * secret, exactly as the real adapter will verify them. The dev-only endpoint
 * POST /api/v1/dev/esign/{txnId}/complete plays the ASP's role (see EsignDevController).
 */
@Component
@ConditionalOnProperty(prefix = "secureedge.integration.esign", name = "mode", havingValue = "mock", matchIfMissing = true)
public class MockEsignAdapter implements EsignPort {

    private final byte[] secret;
    private final ApiCallLogger log;
    private final Duration validity;

    MockEsignAdapter(@Value("${secureedge.integration.esign.callback-secret:dev-esign-callback-secret}") String secret,
            @Value("${secureedge.integration.esign.validity:15m}") Duration validity, ApiCallLogger log) {
        this.secret = secret.getBytes(StandardCharsets.UTF_8);
        this.validity = validity;
        this.log = log;
    }

    @Override
    public Initiation initiate(byte[] pdf, String signerName, String referenceId) {
        String txn = "ESIGN-" + UUID.randomUUID().toString().substring(0, 12).toUpperCase();
        log.log("ESIGN_MOCK", "initiate", referenceId, 1, "{\"bytes\":" + pdf.length + "}",
                "{\"txn\":\"" + txn + "\"}", 200, "INITIATED", null, 10);
        return new Initiation(txn, "/mock-esign/" + txn, Instant.now().plus(validity));
    }

    @Override
    public boolean verifyCallback(String rawBody, String signatureHeader) {
        return signatureHeader != null && MessageDigest.isEqual(sign(rawBody).getBytes(StandardCharsets.UTF_8),
                signatureHeader.getBytes(StandardCharsets.UTF_8));
    }

    /** What the ASP would send in the X-Signature header. */
    public String sign(String rawBody) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(rawBody.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
