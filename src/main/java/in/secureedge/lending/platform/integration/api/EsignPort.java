package in.secureedge.lending.platform.integration.api;

import java.time.Instant;

/** Aadhaar eSign through an ASP (Blueprint 11): redirect + signed callback. */
public interface EsignPort {

    /** Sends the PDF to the ASP; the signer completes eSign at {@code redirectUrl} before {@code expiresAt}. */
    Initiation initiate(byte[] pdf, String signerName, String referenceId);

    /** Verifies the ASP's callback signature (HMAC) over the raw body. */
    boolean verifyCallback(String rawBody, String signatureHeader);

    record Initiation(String transactionId, String redirectUrl, Instant expiresAt) {
    }
}
