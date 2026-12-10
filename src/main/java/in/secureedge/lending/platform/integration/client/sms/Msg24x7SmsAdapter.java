package in.secureedge.lending.platform.integration.client.sms;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import in.secureedge.lending.platform.common.util.Masking;
import in.secureedge.lending.platform.integration.api.SmsPort;
import in.secureedge.lending.platform.integration.client.PayloadMasker;
import in.secureedge.lending.platform.integration.config.SmsProperties;
import in.secureedge.lending.platform.integration.service.ApiCallLogger;
import java.net.http.HttpClient;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.client.RestClient;

/**
 * Transactional SMS through msg24x7 ({@code POST https://control.msg24x7.com/api/v2/SendSMS}, swagger at
 * /swagger/index.html). Active when {@code secureedge.integration.sms.mode=http}.
 *
 * <p>Request: JSON with apiKey, clientId, senderId (DLT header, e.g. SECFTD), mobileNumbers (91XXXXXXXXXX),
 * message (already rendered; must match the DLT-registered text), templateId (DLT template id),
 * principleEntityId (DLT PE ID), coRelator (our reference). Response: {@code {errorCode, errorDescription, data}};
 * errorCode 0 = accepted, data carries the message id.
 *
 * <p>Rules:
 * <ul>
 *   <li>The DLT template id must be the numeric id from the DLT portal. While a template is still a placeholder
 *       (the {@code DLT-...} values in sms_en.properties) nothing is sent: the call is logged as SKIPPED and
 *       an exception is thrown, so the caller's own handling applies (dispatcher re-queues / marks FAILED,
 *       KFS OTP shows an error).</li>
 *   <li>One attempt per call, no automatic retry: an SMS (OTP) must not go out twice after a timeout. The
 *       callers already retry (communication dispatcher, SMS queue).</li>
 *   <li>{@code int_api_log} gets the masked mobile, template id and length, never the text (it can hold an OTP).</li>
 *   <li>Delivery report: {@code GET /api/v2/MessageStatus?MessageId=}; credits: {@code GET /api/v2/Balance}. These
 *       two take the key as a query parameter (the gateway offers no other way); the URL is never logged.</li>
 * </ul>
 */
@Component
@ConditionalOnProperty(prefix = "secureedge.integration.sms", name = "mode", havingValue = "http")
public class Msg24x7SmsAdapter implements SmsPort {

    static final String SEND_PATH = "/api/v2/SendSMS";
    static final String STATUS_PATH = "/api/v2/MessageStatus";
    static final String BALANCE_PATH = "/api/v2/Balance";

    private static final Logger log = LoggerFactory.getLogger(Msg24x7SmsAdapter.class);
    private static final String SYSTEM = "SMS";
    private static final Pattern DLT_ID = Pattern.compile("^\\d{10,25}$");
    private static final int MAX_CORRELATOR = 50;

    private final RestClient client;
    private final SmsProperties props;
    private final ApiCallLogger callLog;
    private final ObjectMapper json;

    Msg24x7SmsAdapter(SmsProperties props, ApiCallLogger callLog, ObjectMapper json) {
        require(props.clientId(), "client-id (SMS_CLIENT_ID)");
        require(props.apiKey(), "api-key (SMS_API_KEY)");
        require(props.senderId(), "sender-id (SMS_SENDER_ID)");
        require(props.entityId(), "entity-id (SMS_ENTITY_ID)");
        this.props = props;
        this.callLog = callLog;
        this.json = json;
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(props.connectTimeout()).build());
        factory.setReadTimeout(props.readTimeout());
        this.client = RestClient.builder().baseUrl(props.baseUrl()).requestFactory(factory).build();
    }

    @Override
    public String send(String mobile, String dltTemplateId, String text, String referenceId) {
        long start = System.nanoTime();
        String endpoint = "send/" + dltTemplateId;
        String number = normalise(mobile);
        boolean unicode = !isAscii(text);
        String masked = "{\"mobile\":\"" + Masking.last4(number) + "\",\"senderId\":\"" + props.senderId()
                + "\",\"templateId\":\"" + dltTemplateId + "\",\"chars\":" + (text == null ? 0 : text.length())
                + ",\"unicode\":" + unicode + "}";
        if (dltTemplateId == null || !DLT_ID.matcher(dltTemplateId).matches()) {
            callLog.log(SYSTEM, endpoint, referenceId, 1, masked, null, null, "SKIPPED",
                    "DLT template id not set (still a placeholder)", 0);
            throw new IllegalStateException("SMS not sent: DLT template id for this message is not set yet ("
                    + dltTemplateId + ")");
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("apiKey", props.apiKey());
        body.put("clientId", props.clientId());
        body.put("senderId", props.senderId());
        body.put("mobileNumbers", number);
        body.put("message", text);
        body.put("templateId", dltTemplateId);
        body.put("principleEntityId", props.entityId());
        body.put("is_Unicode", unicode);
        body.put("is_Flash", false);
        body.put("isRegisteredForDelivery", true);
        body.put("dataCoding", unicode ? 8 : 0);
        body.put("coRelator", correlator(referenceId));
        String raw;
        try {
            raw = client.post().uri(SEND_PATH).contentType(MediaType.APPLICATION_JSON).body(body)
                    .retrieve().body(String.class);
        } catch (RestClientResponseException e) {
            int code = e.getStatusCode().value();
            String error = "HTTP " + code + ": " + shorten(e.getResponseBodyAsString());
            callLog.log(SYSTEM, endpoint, referenceId, 1, masked, null, code, "ERROR", error, elapsed(start));
            log.warn("SMS {} to {} rejected: {}", referenceId, Masking.last4(number), error);
            throw new IllegalStateException("SMS could not be sent: " + error, e);
        } catch (Exception e) {
            callLog.log(SYSTEM, endpoint, referenceId, 1, masked, null, null, "ERROR",
                    e.getClass().getSimpleName() + ": " + e.getMessage(), elapsed(start));
            log.warn("SMS {} to {} failed: {}", referenceId, Masking.last4(number), e.toString());
            throw new IllegalStateException("SMS gateway unavailable: " + e.getMessage(), e);
        }
        Outcome o = parse(raw);
        String loggedResponse = "{\"errorCode\":" + o.errorCode() + ",\"messageId\":\"" + safe(o.messageId()) + "\"}";
        if (!o.ok()) {
            callLog.log(SYSTEM, endpoint, referenceId, 1, masked, loggedResponse, 200, "ERROR", o.error(),
                    elapsed(start));
            log.warn("SMS {} to {} refused by msg24x7: {}", referenceId, Masking.last4(number), o.error());
            throw new IllegalStateException("SMS refused by gateway: " + o.error());
        }
        callLog.log(SYSTEM, endpoint, referenceId, 1, masked, loggedResponse, 200, "SENT", null, elapsed(start));
        return o.messageId() == null || o.messageId().isBlank() ? referenceId : o.messageId();
    }

    // ------------------------------------------------------------------ delivery report and balance

    @Override
    public boolean tracksDelivery() {
        return true;
    }

    @Override
    public DeliveryReport deliveryStatus(String providerRef, String referenceId) {
        long start = System.nanoTime();
        String request = "{\"messageId\":\"" + safe(providerRef) + "\"}";
        try {
            String raw = get(STATUS_PATH, Map.of("MessageId", providerRef));
            JsonNode root = json.readTree(raw == null || raw.isBlank() ? "{}" : raw);
            JsonNode code = field(root, "errorCode");
            if (code == null || code.asInt(-1) != 0) {
                String d = text(field(root, "errorDescription"));
                callLog.log(SYSTEM, "status", referenceId, 1, request, shorten(raw), 200, "ERROR", d, elapsed(start));
                return new DeliveryReport(Delivery.UNKNOWN, d == null ? null : cut(d));
            }
            String detail = statusText(field(root, "data"));
            Delivery status = delivery(detail);
            callLog.log(SYSTEM, "status", referenceId, 1, request, "{\"status\":\"" + safe(detail) + "\"}", 200,
                    status.name(), null, elapsed(start));
            return new DeliveryReport(status, detail == null ? null : cut(detail));
        } catch (Exception e) {
            callLog.log(SYSTEM, "status", referenceId, 1, request, null, null, "ERROR",
                    e.getClass().getSimpleName() + ": " + e.getMessage(), elapsed(start));
            log.warn("SMS delivery status for {} not available: {}", referenceId, e.toString());
            return new DeliveryReport(Delivery.UNKNOWN, null);
        }
    }

    @Override
    public Double balance() {
        long start = System.nanoTime();
        try {
            String raw = get(BALANCE_PATH, Map.of());
            JsonNode root = json.readTree(raw == null || raw.isBlank() ? "{}" : raw);
            JsonNode code = field(root, "errorCode");
            JsonNode data = field(root, "data");
            if (code == null || code.asInt(-1) != 0 || data == null || !data.isArray() || data.isEmpty()) {
                callLog.log(SYSTEM, "balance", null, 1, "{}", shorten(raw), 200, "ERROR",
                        text(field(root, "errorDescription")), elapsed(start));
                return null;
            }
            JsonNode pick = data.get(0);
            for (JsonNode item : data) {
                String product = text(field(item, "productTypeName"));
                if (product != null && product.toLowerCase(java.util.Locale.ROOT).contains("sms")) {
                    pick = item;
                    break;
                }
            }
            JsonNode credits = field(pick, "credits");
            Double value = credits == null || !credits.isNumber() ? null : credits.asDouble();
            callLog.log(SYSTEM, "balance", null, 1, "{}", "{\"credits\":" + value + "}", 200,
                    value == null ? "ERROR" : "OK", null, elapsed(start));
            return value;
        } catch (Exception e) {
            callLog.log(SYSTEM, "balance", null, 1, "{}", null, null, "ERROR",
                    e.getClass().getSimpleName() + ": " + e.getMessage(), elapsed(start));
            log.warn("SMS balance not available: {}", e.toString());
            return null;
        }
    }

    private String get(String path, Map<String, String> params) {
        Map<String, Object> vars = new LinkedHashMap<>(params);
        vars.put("apiKey", props.apiKey());
        vars.put("clientId", props.clientId());
        return client.get().uri(b -> {
            b.path(path).queryParam("ApiKey", "{apiKey}").queryParam("ClientId", "{clientId}");
            params.keySet().forEach(k -> b.queryParam(k, "{" + k + "}"));
            return b.build(vars);
        }).retrieve().body(String.class);
    }

    /** The status text inside data: a plain string, a JSON string, or an object / list with a status field. */
    private String statusText(JsonNode data) {
        if (data == null || data.isNull()) {
            return null;
        }
        if (data.isTextual()) {
            String t = data.asText().trim();
            if (t.startsWith("{") || t.startsWith("[")) {
                try {
                    return statusText(json.readTree(t));
                } catch (Exception ignored) {
                    return t;
                }
            }
            return t;
        }
        JsonNode item = data.isArray() && !data.isEmpty() ? data.get(0) : data;
        for (String name : new String[] {"status", "deliveryStatus", "messageStatus", "dlrStatus", "statusText"}) {
            String v = text(field(item, name));
            if (v != null) {
                return v;
            }
        }
        return text(item);
    }

    /** Gateway status words (DELIVRD, Delivered, UNDELIV, Failed, Submitted, ...) to our states. */
    static Delivery delivery(String detail) {
        if (detail == null || detail.isBlank()) {
            return Delivery.UNKNOWN;
        }
        String s = detail.toUpperCase(java.util.Locale.ROOT);
        if (s.contains("UNDELIV") || s.contains("FAIL") || s.contains("REJECT") || s.contains("EXPIRE")
                || s.contains("DND") || s.contains("BLOCK") || s.contains("INVALID") || s.contains("ERROR")) {
            return Delivery.FAILED;
        }
        if (s.contains("DELIV")) {
            return Delivery.DELIVERED;
        }
        if (s.contains("SUBMIT") || s.contains("PENDING") || s.contains("SENT") || s.contains("ROUTE")
                || s.contains("ACCEPT") || s.contains("QUEUE") || s.contains("PROCESS") || s.contains("AWAIT")) {
            return Delivery.PENDING;
        }
        return Delivery.UNKNOWN;
    }

    private static String cut(String s) {
        return s.length() <= 60 ? s : s.substring(0, 60);
    }

    // ------------------------------------------------------------------ response

    record Outcome(boolean ok, int errorCode, String messageId, String error) {
    }

    /**
     * {@code {"errorCode":0,"errorDescription":"Success","data":...}}; data is either the message id (text) or a
     * list/object with messageId and a per-number messageErrorCode. Field names are read case-insensitively.
     */
    Outcome parse(String raw) {
        JsonNode root;
        try {
            root = json.readTree(raw == null || raw.isBlank() ? "{}" : raw);
        } catch (Exception e) {
            return new Outcome(false, -1, null, "Unreadable gateway response: " + shorten(raw));
        }
        JsonNode codeNode = field(root, "errorCode");
        int code = codeNode == null ? -1 : codeNode.asInt(-1);
        String description = text(field(root, "errorDescription"));
        if (code != 0) {
            return new Outcome(false, code, null, "msg24x7 error " + code + (description == null ? "" : ": " + description));
        }
        JsonNode data = field(root, "data");
        JsonNode item = data != null && data.isArray() && !data.isEmpty() ? data.get(0) : data;
        if (item != null && item.isObject()) {
            JsonNode perNumber = field(item, "messageErrorCode");
            if (perNumber != null && perNumber.asInt(0) != 0) {
                String d = text(field(item, "messageErrorDescription"));
                return new Outcome(false, perNumber.asInt(), null,
                        "msg24x7 error " + perNumber.asInt() + (d == null ? "" : ": " + d));
            }
            return new Outcome(true, 0, text(field(item, "messageId")), null);
        }
        return new Outcome(true, 0, text(item), null);
    }

    private static JsonNode field(JsonNode node, String name) {
        if (node == null || !node.isObject()) {
            return null;
        }
        for (Iterator<String> it = node.fieldNames(); it.hasNext();) {
            String f = it.next();
            if (f.equalsIgnoreCase(name)) {
                return node.get(f);
            }
        }
        return null;
    }

    private static String text(JsonNode n) {
        return n == null || n.isNull() || n.isContainerNode() ? null : n.asText();
    }

    // ------------------------------------------------------------------ helpers

    /** 9876543210 / +91 98765 43210 / 919876543210 -> 919876543210. */
    static String normalise(String mobile) {
        String d = mobile == null ? "" : mobile.replaceAll("\\D", "");
        if (d.length() == 11 && d.startsWith("0")) {
            d = d.substring(1);
        }
        if (d.length() == 10) {
            return "91" + d;
        }
        if (d.length() == 12 && d.startsWith("91")) {
            return d;
        }
        throw new IllegalArgumentException("Not a valid Indian mobile number: " + Masking.last4(d));
    }

    private static boolean isAscii(String s) {
        return s == null || s.chars().allMatch(c -> c < 128);
    }

    private static String correlator(String ref) {
        if (ref == null) {
            return null;
        }
        return ref.length() <= MAX_CORRELATOR ? ref : ref.substring(0, MAX_CORRELATOR);
    }

    private static void require(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("SMS_MODE=http needs secureedge.integration.sms." + name);
        }
    }

    private static String shorten(String s) {
        if (s == null) {
            return "";
        }
        String t = s.replaceAll("\\s+", " ").trim();
        return PayloadMasker.mask(t.length() <= 300 ? t : t.substring(0, 300) + "...");
    }

    private static String safe(String s) {
        return s == null ? "" : s.replace("\\", "/").replace("\"", "'");
    }

    private static long elapsed(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000;
    }
}
