package in.secureedge.lending.platform.integration.client.verifyedge;

import in.secureedge.lending.platform.integration.config.VerifyEdgeProperties;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import in.secureedge.lending.platform.integration.api.CheckResult;
import in.secureedge.lending.platform.integration.api.IdentityVerificationPort;
import in.secureedge.lending.platform.integration.api.VerificationStatus;
import in.secureedge.lending.platform.integration.service.ApiCallLogger;
import in.secureedge.lending.platform.integration.service.ExternalCallGuard;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import in.secureedge.lending.platform.integration.client.PayloadMasker;
import java.net.http.HttpClient;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.RestClient;

/**
 * Verify Edge REST adapter (https://verify.secureedge.in/docs, base URL .../api/v1/platform).
 *
 * <p>Every call is a POST to {@code /execute/<api>} with the {@code client-id} and {@code x-api-key} headers.
 * Success envelope: {@code {"status":"TXN", "data":{...}}}; failure: {@code status} NOT_FOUND / ERR.
 *
 * <ul>
 *   <li>PAN: {@code pan-plus} first (returns the registered name); if it is down (timeout, 5xx, ERR) the
 *       {@code uti-pan-verification} API is used as a fallback (returns name_match / dob_match flags).</li>
 *   <li>UPI name: {@code contact-upi-directory} (mobile -> VPAs), then {@code upi-verification} on the VPAs
 *       (VPA -> name), first valid one wins.</li>
 *   <li>Bank account: {@code bank-account-verification} (penny drop).</li>
 *   <li>IFSC: {@code ifsc-lookup}.</li>
 *   <li>Cheque OCR: {@code document-ocr/cheque} (multipart upload, JPEG / PNG / WEBP up to 5 MB).</li>
 * </ul>
 *
 * <p>Retries on network errors, timeouts, 5xx and 429 (default 2 extra attempts, linear backoff). A 404 is
 * NOT_FOUND and other 4xx about the input are INVALID, but 401/403 (credentials) and "insufficient balance"
 * are our problem, not the customer's, so they are ERROR. After the last failure the result is ERROR and
 * the KYC module sends the check to manual REVIEW (Blueprint 11).
 */
@Component
@ConditionalOnProperty(prefix = "secureedge.integration.verify-edge", name = "mode", havingValue = "http")
class VerifyEdgeHttpAdapter implements IdentityVerificationPort {

    static final String PAN_PLUS = "/execute/pan-plus";
    static final String UTI_PAN = "/execute/uti-pan-verification";
    static final String UPI_DIRECTORY = "/execute/contact-upi-directory";
    static final String UPI_VERIFY = "/execute/upi-verification";
    static final String BANK_ACCOUNT = "/execute/bank-account-verification";
    static final String IFSC = "/execute/ifsc-lookup";
    static final String CHEQUE_OCR = "/execute/document-ocr/cheque";

    /** Image types and size Verify Edge accepts for cheque OCR. */
    static final List<String> OCR_TYPES = List.of("image/jpeg", "image/jpg", "image/png", "image/webp");
    static final int OCR_MAX_BYTES = 5 * 1024 * 1024;

    /** At most this many VPAs of one mobile are checked for a name (each check is billed). */
    static final int MAX_VPAS = 3;

    private static final Logger log = LoggerFactory.getLogger(VerifyEdgeHttpAdapter.class);
    private static final String SYSTEM = "VERIFYEDGE";

    private final RestClient client;
    private final VerifyEdgeProperties props;
    private final ApiCallLogger callLog;
    private final ObjectMapper json;
    private final ExternalCallGuard guard;

    VerifyEdgeHttpAdapter(VerifyEdgeProperties props, ApiCallLogger callLog, ObjectMapper json) {
        this(props, callLog, json, ExternalCallGuard.defaults());
    }

    @Autowired
    VerifyEdgeHttpAdapter(VerifyEdgeProperties props, ApiCallLogger callLog, ObjectMapper json, ExternalCallGuard guard) {
        if (props.baseUrl() == null || props.baseUrl().isBlank()) {
            throw new IllegalStateException("secureedge.integration.verify-edge.base-url is required in http mode");
        }
        this.props = props;
        this.callLog = callLog;
        this.json = json;
        this.guard = guard;
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(props.connectTimeout()).build());
        factory.setReadTimeout(props.readTimeout());
        this.client = RestClient.builder()
                .baseUrl(props.baseUrl())
                .requestFactory(factory)
                .defaultHeader("client-id", props.clientId() == null ? "" : props.clientId())
                .defaultHeader("x-api-key", props.apiKey() == null ? "" : props.apiKey())
                .build();
    }

    // ------------------------------------------------------------------ PAN

    @Override
    public CheckResult verifyPan(String pan, String nameHint, LocalDate dob, String ref) {
        Reply plus = call(PAN_PLUS, Map.of("pan_number", pan), ref);
        if (plus.status() != VerificationStatus.ERROR) {
            return panPlusResult(plus);
        }
        log.warn("Verify Edge PAN Plus unavailable for {}, falling back to UTI PAN verification", ref);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("pan_number", pan);
        body.put("cardName", nameHint);
        body.put("dob", dob == null ? null : dob.toString());
        Reply uti = call(UTI_PAN, body, ref);
        if (uti.status() == VerificationStatus.ERROR) {
            return uti.result(null, "PAN services unavailable (PAN Plus and UTI)");
        }
        return utiResult(uti, nameHint);
    }

    private static CheckResult panPlusResult(Reply r) {
        if (r.status() != VerificationStatus.VERIFIED) {
            return r.result(null, r.message());
        }
        JsonNode d = r.data();
        String panStatus = text(d, "pan_status");
        if (isInvalidPanStatus(panStatus)) {
            return r.withStatus(VerificationStatus.INVALID, text(d, "name"), "PAN status: " + panStatus);
        }
        return r.result(text(d, "name"), panStatus == null ? null : "PAN status: " + panStatus);
    }

    /**
     * UTI does not return the registered name, only whether the name we sent matches. A match returns our
     * own name (KYC scores it 100); a mismatch returns no name (KYC scores it 0 -> FAILED, overridable).
     */
    private static CheckResult utiResult(Reply r, String nameHint) {
        if (r.status() != VerificationStatus.VERIFIED) {
            return r.result(null, r.message());
        }
        JsonNode d = r.data();
        String panStatus = text(d, "pan_status");
        if (isInvalidPanStatus(panStatus)) {
            return r.withStatus(VerificationStatus.INVALID, null, "PAN status: " + panStatus + " (UTI)");
        }
        boolean nameMatch = yes(d.get("name_match"));
        String note = "Checked via UTI fallback; name match: " + (nameMatch ? "yes" : "no")
                + ", DOB match: " + (yes(d.get("dob_match")) ? "yes" : "no");
        return r.result(nameMatch ? nameHint : null, note);
    }

    private static boolean isInvalidPanStatus(String panStatus) {
        if (panStatus == null) {
            return false;
        }
        String s = panStatus.toUpperCase(Locale.ROOT);
        return s.contains("INVALID") || s.contains("DEACTIVAT") || s.contains("DELETED") || s.contains("FAKE")
                || s.contains("NOT VALID");
    }

    // ------------------------------------------------------------------ UPI

    @Override
    public CheckResult mobileToUpiName(String mobile, String nameHint, String ref) {
        Reply dir = call(UPI_DIRECTORY, Map.of("mobile_number", mobile), ref);
        if (dir.status() != VerificationStatus.VERIFIED) {
            return dir.result(null, dir.message());
        }
        JsonNode vpas = dir.data().path("upi_list");
        if (!vpas.isArray() || vpas.isEmpty()) {
            return dir.withStatus(VerificationStatus.NOT_FOUND, null, "No UPI ID linked to this mobile");
        }
        Reply last = dir;
        int checked = 0;
        for (JsonNode vpa : vpas) {
            if (checked++ == MAX_VPAS) {
                break;
            }
            Reply v = call(UPI_VERIFY, Map.of("vpa", vpa.asText()), ref);
            last = v;
            if (v.status() == VerificationStatus.VERIFIED && !"false".equalsIgnoreCase(text(v.data(), "is_valid"))
                    && text(v.data(), "name") != null) {
                return v.result(text(v.data(), "name"), null);
            }
        }
        return last.status() == VerificationStatus.ERROR ? last.result(null, last.message())
                : last.withStatus(VerificationStatus.NOT_FOUND, null, "No valid UPI ID with a name for this mobile");
    }

    // ------------------------------------------------------------------ bank account / IFSC

    @Override
    public CheckResult verifyBankAccount(String accountNumber, String ifsc, String nameHint, String ref) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("account_number", accountNumber);
        body.put("ifsc", ifsc);
        body.put("name", nameHint);
        Reply r = call(BANK_ACCOUNT, body, ref);
        if (r.status() != VerificationStatus.VERIFIED) {
            return r.result(null, r.message());
        }
        JsonNode d = r.data();
        // The docs show data.account_exists + data.name_at_bank; live responses show verified + data.active
        // + data.beneficiary_name. Both shapes are read.
        String name = text(d, "name_at_bank") != null ? text(d, "name_at_bank") : text(d, "beneficiary_name");
        if (!accountExists(d, r.root())) {
            String reason = text(d, "reason");
            return r.withStatus(VerificationStatus.INVALID, name,
                    "Account not active or does not exist" + (reason == null ? "" : ": " + reason));
        }
        return r.result(name, null);
    }

    /** account_exists, else active, else top-level verified; true when the response says nothing. */
    private static boolean accountExists(JsonNode data, JsonNode root) {
        if (data.has("account_exists")) {
            return yes(data.get("account_exists"));
        }
        if (data.has("active")) {
            return yes(data.get("active"));
        }
        return !root.has("verified") || yes(root.get("verified"));
    }

    @Override
    public CheckResult lookupIfsc(String ifsc, String ref) {
        Reply r = call(IFSC, Map.of("ifsc", ifsc), ref);
        if (r.status() != VerificationStatus.VERIFIED) {
            return r.result(null, r.message());
        }
        String bank = text(r.data(), "bank");
        if (bank == null) {
            return r.withStatus(VerificationStatus.NOT_FOUND, null, "IFSC not found");
        }
        String branch = text(r.data(), "branch");
        return r.result(branch == null ? bank : bank + " - " + branch, null);
    }

    // ------------------------------------------------------------------ cheque OCR

    /**
     * Reads the cheque with Verify Edge. The image is uploaded as {@code cheque_image} and never written to
     * int_api_log (only its size). PDFs and files over 5 MB are not sent (the vendor rejects them, and each call
     * is billed): the result is ERROR so the officer enters the bank details by hand.
     */
    @Override
    public ChequeOcrResult ocrCheque(byte[] image, String contentType, String nameHint, String ref) {
        String type = contentType == null ? "" : contentType.toLowerCase(Locale.ROOT);
        if (!OCR_TYPES.contains(type) || image.length > OCR_MAX_BYTES) {
            return new ChequeOcrResult(VerificationStatus.ERROR, null, null, null, null, null, null,
                    "Cheque OCR needs a JPG, PNG or WEBP image up to 5 MB: enter the bank details by hand");
        }
        String fileName = "cheque." + type.substring(type.indexOf('/') + 1);
        MultiValueMap<String, Object> form = new LinkedMultiValueMap<>();
        form.add("cheque_image", new ByteArrayResource(image) {
            @Override
            public String getFilename() {
                return fileName;
            }
        });
        String logged = "{\"cheque_image\":\"<" + image.length + " bytes>\",\"contentType\":\"" + type + "\"}";
        Reply r = call(CHEQUE_OCR, form, MediaType.MULTIPART_FORM_DATA, logged, ref);
        if (r.status() != VerificationStatus.VERIFIED) {
            return new ChequeOcrResult(r.status(), null, null, null, null, r.vendorRef(), r.logId(), r.message());
        }
        JsonNode d = r.data();
        String ifsc = first(d, "ifsc", "ifsc_code");
        return new ChequeOcrResult(VerificationStatus.VERIFIED, digits(first(d, "account_number")),
                ifsc == null ? null : ifsc.trim().toUpperCase(Locale.ROOT), first(d, "payee_name", "account_holder"),
                first(d, "cheque_number"), r.vendorRef(), r.logId(), null);
    }

    /** First non-blank text among the fields (the docs and live responses name some fields differently). */
    private static String first(JsonNode n, String... fields) {
        for (String f : fields) {
            String v = text(n, f);
            if (v != null && !v.isBlank()) {
                return v.trim();
            }
        }
        return null;
    }

    private static String digits(String v) {
        return v == null ? null : v.replaceAll("[^0-9]", "");
    }

    // ------------------------------------------------------------------ transport

    /** One API call with retries; the reply carries the mapped status, the parsed body and the log row. */
    private Reply call(String path, Object body, String ref) {
        return call(path, body, MediaType.APPLICATION_JSON, PayloadMasker.mask(write(body)), ref);
    }

    private Reply call(String path, Object body, MediaType type, String maskedRequest, String ref) {
        int attempts = props.retries() + 1;
        Reply last = null;
        // One breaker per API: when PAN Plus is down the PAN check falls back to UTI at once instead of waiting for time-outs.
        CircuitBreaker breaker = guard.breaker(SYSTEM + ":" + path);
        for (int attempt = 1; attempt <= attempts; attempt++) {
            long start = System.nanoTime();
            if (!guard.permit(breaker)) {
                Long logId = callLog.log(SYSTEM, path, ref, attempt, maskedRequest, null, null, "ERROR",
                        "Circuit open: calls paused after repeated failures", 0);
                log.warn("Verify Edge {} skipped: circuit open", path);
                return new Reply(VerificationStatus.ERROR, json.createObjectNode(), logId, "Verification service unavailable");
            }
            boolean reported = false;
            try {
                String raw = client.post().uri(path).contentType(type).body(body)
                        .retrieve().body(String.class);
                guard.success(breaker, System.nanoTime() - start);
                reported = true;
                JsonNode root = json.readTree(raw == null || raw.isBlank() ? "{}" : raw);
                VerificationStatus status = envelopeStatus(root);
                String message = status == VerificationStatus.VERIFIED ? null : text(root, "message");
                Long logId = callLog.log(SYSTEM, path, ref, attempt, maskedRequest, PayloadMasker.mask(raw), 200,
                        status.name(), message, elapsed(start));
                return new Reply(status, root, logId, message == null ? defaultMessage(status) : message);
            } catch (HttpClientErrorException e) {
                int code = e.getStatusCode().value();
                String raw = e.getResponseBodyAsString();
                String message = messageOf(raw, e.getStatusText());
                VerificationStatus status = clientErrorStatus(code, message);
                Long logId = callLog.log(SYSTEM, path, ref, attempt, maskedRequest, PayloadMasker.mask(raw), code,
                        status.name(), message, elapsed(start));
                last = new Reply(status, parse(raw), logId, "Verify Edge: " + message);
                if (code != 429) {
                    guard.success(breaker, System.nanoTime() - start); // a definitive answer: the vendor is up
                    return last; // no retry
                }
                guard.failure(breaker, System.nanoTime() - start, e);
                log.warn("Verify Edge {} attempt {}/{} busy (429)", path, attempt, attempts);
            } catch (Exception e) {
                if (!reported) {
                    guard.failure(breaker, System.nanoTime() - start, e);
                }
                Integer http = e instanceof HttpServerErrorException se ? se.getStatusCode().value() : null;
                Long logId = callLog.log(SYSTEM, path, ref, attempt, maskedRequest, null, http, "ERROR",
                        e.getClass().getSimpleName() + ": " + e.getMessage(), elapsed(start));
                log.warn("Verify Edge {} attempt {}/{} failed: {}", path, attempt, attempts, e.toString());
                last = new Reply(VerificationStatus.ERROR, json.createObjectNode(), logId,
                        "Verification service unavailable");
            }
            if (attempt < attempts) {
                sleep(props.retryBackoff().toMillis() * attempt);
            }
        }
        return last;
    }

    /** status TXN -> VERIFIED; NOT_FOUND / DETAILS_NOT_FOUND -> NOT_FOUND; ERR or anything else -> ERROR. */
    static VerificationStatus envelopeStatus(JsonNode root) {
        String status = text(root, "status") == null ? "" : text(root, "status").toUpperCase(Locale.ROOT);
        String sub = text(root, "sub_code") == null ? "" : text(root, "sub_code").toUpperCase(Locale.ROOT);
        if (status.contains("NOT_FOUND") || sub.contains("NOT_FOUND")) {
            return VerificationStatus.NOT_FOUND;
        }
        if ("TXN".equals(status) || "SUCCESS".equals(status)) {
            return VerificationStatus.VERIFIED;
        }
        return VerificationStatus.ERROR;
    }

    /**
     * 404 -> NOT_FOUND. 401/403 (our credentials), 429 (busy) and "insufficient balance" -> ERROR, so the
     * applicant is not failed for our own problem. Any other 4xx is a rejected input -> INVALID.
     */
    static VerificationStatus clientErrorStatus(int code, String message) {
        if (code == 404) {
            return VerificationStatus.NOT_FOUND;
        }
        boolean balance = message != null && message.toLowerCase(Locale.ROOT).contains("balance");
        if (code == 401 || code == 403 || code == 429 || balance) {
            return VerificationStatus.ERROR;
        }
        return VerificationStatus.INVALID;
    }

    private static String defaultMessage(VerificationStatus status) {
        return switch (status) {
            case VERIFIED -> null;
            case NOT_FOUND -> "No record found";
            case INVALID -> "Rejected by Verify Edge";
            case ERROR -> "Verification service unavailable";
        };
    }

    private String messageOf(String raw, String fallback) {
        String m = text(parse(raw), "message");
        return m == null ? fallback : m;
    }

    private JsonNode parse(String raw) {
        try {
            return json.readTree(raw == null || raw.isBlank() ? "{}" : raw);
        } catch (Exception e) {
            return json.createObjectNode();
        }
    }

    private static String text(JsonNode n, String field) {
        JsonNode v = n == null ? null : n.get(field);
        return v == null || v.isNull() || v.isMissingNode() ? null : v.asText();
    }

    /** true / "true" / "yes" / "y" / "match" / "matched" -> true. */
    private static boolean yes(JsonNode v) {
        if (v == null || v.isNull()) {
            return false;
        }
        if (v.isBoolean()) {
            return v.booleanValue();
        }
        String s = v.asText().trim().toLowerCase(Locale.ROOT);
        return s.equals("true") || s.equals("yes") || s.equals("y") || s.equals("match") || s.equals("matched");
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

    /** Mapped reply of one API: status, whole response, data node, log row and reason. */
    private record Reply(VerificationStatus status, JsonNode root, Long logId, String message) {

        JsonNode data() {
            JsonNode d = root.get("data");
            return d == null || d.isNull() ? root.path("data") : d;
        }

        String vendorRef() {
            return text(root, "transaction_id");
        }

        CheckResult result(String name, String note) {
            return new CheckResult(status, name, vendorRef(), logId, status == VerificationStatus.VERIFIED ? note : message);
        }

        CheckResult withStatus(VerificationStatus s, String name, String note) {
            return new CheckResult(s, name, vendorRef(), logId, note);
        }
    }
}
