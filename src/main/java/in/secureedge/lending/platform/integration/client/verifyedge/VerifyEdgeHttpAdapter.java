package in.secureedge.lending.platform.integration.client.verifyedge;

import in.secureedge.lending.platform.integration.config.VerifyEdgeProperties;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import in.secureedge.lending.platform.integration.api.CheckResult;
import in.secureedge.lending.platform.integration.api.IdentityVerificationPort;
import in.secureedge.lending.platform.integration.api.VerificationStatus;
import in.secureedge.lending.platform.integration.service.ApiCallLogger;
import in.secureedge.lending.platform.integration.client.PayloadMasker;
import java.net.http.HttpClient;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

/**
 * Verify Edge REST adapter.
 *
 * <p><b>The request/response field names below are ASSUMED</b> (see docs/integrations/VERIFY_EDGE.md);
 * confirm them with the Verify Edge team and adjust only the {@code map*} methods and paths. Retry,
 * timeouts, masking, logging and the port contract stay as they are.
 *
 * <p>Retries on network errors / timeouts / 5xx (default 2 extra attempts with linear backoff). A 4xx
 * is a definitive answer and is not retried. After the last failure the result is ERROR and the caller
 * falls back to a manual check (Blueprint 11).
 */
@Component
@ConditionalOnProperty(prefix = "secureedge.integration.verify-edge", name = "mode", havingValue = "http")
class VerifyEdgeHttpAdapter implements IdentityVerificationPort {

    private static final Logger log = LoggerFactory.getLogger(VerifyEdgeHttpAdapter.class);
    private static final String SYSTEM = "VERIFYEDGE";

    private final RestClient client;
    private final VerifyEdgeProperties props;
    private final ApiCallLogger callLog;
    private final ObjectMapper json;

    VerifyEdgeHttpAdapter(VerifyEdgeProperties props, ApiCallLogger callLog, ObjectMapper json) {
        if (props.baseUrl() == null || props.baseUrl().isBlank()) {
            throw new IllegalStateException("secureedge.integration.verify-edge.base-url is required in http mode");
        }
        this.props = props;
        this.callLog = callLog;
        this.json = json;
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(props.connectTimeout()).build());
        factory.setReadTimeout(props.readTimeout());
        this.client = RestClient.builder()
                .baseUrl(props.baseUrl())
                .requestFactory(factory)
                .defaultHeader("X-Api-Key", props.apiKey() == null ? "" : props.apiKey())
                .build();
    }

    @Override
    public CheckResult verifyPan(String pan, String nameHint, LocalDate dob, String ref) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("pan", pan);
        body.put("name", nameHint);
        body.put("dob", dob == null ? null : dob.toString());
        body.put("referenceId", ref);
        return call(HttpMethod.POST, "/pan/verify", body, ref, "registeredName");
    }

    @Override
    public CheckResult mobileToUpiName(String mobile, String nameHint, String ref) {
        return call(HttpMethod.POST, "/upi/mobile-lookup", Map.of("mobile", mobile, "referenceId", ref), ref, "upiName");
    }

    @Override
    public CheckResult verifyBankAccount(String accountNumber, String ifsc, String nameHint, String ref) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("accountNumber", accountNumber);
        body.put("ifsc", ifsc);
        body.put("name", nameHint);
        body.put("referenceId", ref);
        return call(HttpMethod.POST, "/bank-account/verify", body, ref, "accountHolderName");
    }

    @Override
    public CheckResult lookupIfsc(String ifsc, String ref) {
        return call(HttpMethod.GET, "/ifsc/" + ifsc, null, ref, null);
    }

    @Override
    public ChequeOcrResult ocrCheque(byte[] image, String contentType, String nameHint, String ref) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("image", java.util.Base64.getEncoder().encodeToString(image));
        body.put("contentType", contentType);
        body.put("referenceId", ref);
        // the image is not written to int_api_log: only its size
        String logged = "{\"image\":\"<" + image.length + " bytes>\",\"contentType\":\"" + contentType + "\"}";
        Exec e = exec(HttpMethod.POST, "/cheque/ocr", body, logged, ref, "accountHolderName");
        JsonNode n = e.node();
        CheckResult r = e.result();
        return new ChequeOcrResult(r.status(), n == null ? null : textOrNull(n, "accountNumber"),
                n == null ? null : upper(textOrNull(n, "ifsc")), r.nameReturned(), n == null ? null : textOrNull(n, "chequeNumber"),
                r.vendorRef(), r.apiLogId(), r.message());
    }

    private static String upper(String v) {
        return v == null ? null : v.trim().toUpperCase(java.util.Locale.ROOT);
    }

    private CheckResult call(HttpMethod method, String path, Object body, String ref, String nameField) {
        return exec(method, path, body, body == null ? null : PayloadMasker.mask(write(body)), ref, nameField).result();
    }

    /** The mapped result and the raw response (null when there is none), for calls that return more than a name. */
    private record Exec(CheckResult result, JsonNode node) {
    }

    private Exec exec(HttpMethod method, String path, Object body, String maskedRequest, String ref, String nameField) {
        int attempts = props.retries() + 1;
        CheckResult last = null;
        for (int attempt = 1; attempt <= attempts; attempt++) {
            long start = System.nanoTime();
            try {
                RestClient.RequestBodySpec spec = client.method(method).uri(path).contentType(MediaType.APPLICATION_JSON);
                if (body != null) {
                    spec.body(body);
                }
                String raw = spec.retrieve().body(String.class);
                long ms = elapsed(start);
                JsonNode node = json.readTree(raw == null ? "{}" : raw);
                CheckResult mapped = map(node, nameField);
                Long logId = callLog.log(SYSTEM, path, ref, attempt, maskedRequest, PayloadMasker.mask(raw), 200,
                        mapped.status().name(), mapped.message(), ms);
                return new Exec(new CheckResult(mapped.status(), mapped.nameReturned(), mapped.vendorRef(), logId,
                        mapped.message()), node);
            } catch (HttpClientErrorException e) {
                // 4xx: the vendor answered definitively (bad input / not found). No retry.
                long ms = elapsed(start);
                VerificationStatus status = e.getStatusCode().value() == 404 ? VerificationStatus.NOT_FOUND
                        : VerificationStatus.INVALID;
                Long logId = callLog.log(SYSTEM, path, ref, attempt, maskedRequest,
                        PayloadMasker.mask(e.getResponseBodyAsString()), e.getStatusCode().value(), status.name(),
                        e.getStatusText(), ms);
                return new Exec(new CheckResult(status, null, null, logId, "Rejected by Verify Edge: " + e.getStatusText()), null);
            } catch (Exception e) {
                long ms = elapsed(start);
                Integer http = e instanceof org.springframework.web.client.HttpServerErrorException se
                        ? se.getStatusCode().value() : null;
                Long logId = callLog.log(SYSTEM, path, ref, attempt, maskedRequest, null, http, "ERROR",
                        e.getClass().getSimpleName() + ": " + e.getMessage(), ms);
                log.warn("Verify Edge {} attempt {}/{} failed: {}", path, attempt, attempts, e.toString());
                last = new CheckResult(VerificationStatus.ERROR, null, null, logId,
                        "Verification service unavailable");
                sleep(props.retryBackoff().toMillis() * attempt);
            }
        }
        return new Exec(last, null);
    }

    /** ASSUMED response: {"status":"VALID|NOT_FOUND|INVALID","<nameField>":"...","txnId":"..."} (+bank/branch for IFSC). */
    private static CheckResult map(JsonNode n, String nameField) {
        String status = n.path("status").asText("");
        VerificationStatus s = switch (status.toUpperCase()) {
            case "VALID", "ACTIVE", "SUCCESS", "VERIFIED" -> VerificationStatus.VERIFIED;
            case "NOT_FOUND", "NO_RECORD" -> VerificationStatus.NOT_FOUND;
            case "INVALID", "INACTIVE", "CLOSED" -> VerificationStatus.INVALID;
            default -> VerificationStatus.ERROR;
        };
        String name = nameField != null ? textOrNull(n, nameField)
                : textOrNull(n, "bank") == null ? null : textOrNull(n, "bank") + " - " + n.path("branch").asText("");
        return new CheckResult(s, name, textOrNull(n, "txnId"), null,
                s == VerificationStatus.VERIFIED ? null : n.path("message").asText(status));
    }

    private static String textOrNull(JsonNode n, String field) {
        JsonNode v = n.get(field);
        return v == null || v.isNull() ? null : v.asText();
    }

    private String write(Object body) {
        try {
            return json.writeValueAsString(body);
        } catch (Exception e) {
            return "{}";
        }
    }

    private static long elapsed(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000;
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
