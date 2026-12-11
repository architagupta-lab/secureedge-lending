package in.secureedge.lending.platform.integration.client.sms;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import in.secureedge.lending.platform.integration.api.SmsPort.Delivery;
import in.secureedge.lending.platform.integration.config.SmsProperties;
import in.secureedge.lending.platform.integration.service.ApiCallLogger;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** Adapter against a local HTTP server that answers like msg24x7 /api/v2/SendSMS. */
class Msg24x7SmsAdapterTest {

    private static final String DLT = "1707170000000000001";
    private static final String TEXT = "Your OTP to accept the Key Fact Statement for loan APP-1 of Rs 500000 is 123456. "
            + "Valid 10 minutes. Do not share. - SecureEdge Bank";

    private HttpServer server;
    private final List<String> requests = new CopyOnWriteArrayList<>();
    private volatile int status = 200;
    private volatile String answer = "{\"errorCode\":0,\"errorDescription\":\"Success\",\"data\":\"MSG-123\"}";
    private final ApiCallLogger callLog = mock(ApiCallLogger.class);
    private final ObjectMapper json = new ObjectMapper();
    private Msg24x7SmsAdapter adapter;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", ex -> {
            requests.add(ex.getRequestMethod() + " " + ex.getRequestURI().getPath()
                    + (ex.getRequestURI().getRawQuery() == null ? "" : "?" + ex.getRequestURI().getRawQuery()) + " "
                    + new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] out = answer.getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(status, out.length);
            ex.getResponseBody().write(out);
            ex.close();
        });
        server.start();
        adapter = new Msg24x7SmsAdapter(props("client_test", "key_test"), callLog, json);
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private SmsProperties props(String clientId, String apiKey) {
        return new SmsProperties("http", "http://127.0.0.1:" + server.getAddress().getPort(), clientId, apiKey,
                "SECFTD", "1701166436728776010", Duration.ofSeconds(2), Duration.ofSeconds(2));
    }

    private JsonNode body() throws IOException {
        String r = requests.get(0);
        return json.readTree(r.substring(r.indexOf('{')));
    }

    @Test
    void sendsDltFieldsAndReturnsMessageId() throws IOException {
        String id = adapter.send("98765 43210", DLT, TEXT, "APP-1/KFS");

        assertThat(id).isEqualTo("MSG-123");
        assertThat(requests).hasSize(1);
        assertThat(requests.get(0)).startsWith("POST /api/v2/SendSMS ");
        JsonNode b = body();
        assertThat(b.get("apiKey").asText()).isEqualTo("key_test");
        assertThat(b.get("clientId").asText()).isEqualTo("client_test");
        assertThat(b.get("senderId").asText()).isEqualTo("SECFTD");
        assertThat(b.get("mobileNumbers").asText()).isEqualTo("919876543210");
        assertThat(b.get("message").asText()).isEqualTo(TEXT);
        assertThat(b.get("templateId").asText()).isEqualTo(DLT);
        assertThat(b.get("principleEntityId").asText()).isEqualTo("1701166436728776010");
        assertThat(b.get("is_Unicode").asBoolean()).isFalse();
        assertThat(b.get("dataCoding").asInt()).isZero();
        assertThat(b.get("isRegisteredForDelivery").asBoolean()).isTrue();
        assertThat(b.get("coRelator").asText()).isEqualTo("APP-1/KFS");

        ArgumentCaptor<String> request = ArgumentCaptor.forClass(String.class);
        verify(callLog).log(eq("SMS"), eq("send/" + DLT), eq("APP-1/KFS"), eq(1), request.capture(), any(),
                eq(200), eq("SENT"), any(), anyLong());
        assertThat(request.getValue()).contains("XXXXXXXX3210").doesNotContain("123456").doesNotContain("9876543210")
                .doesNotContain("key_test");
    }

    @Test
    void readsMessageIdFromListAnswer() {
        answer = "{\"ErrorCode\":0,\"ErrorDescription\":\"Success\",\"Data\":[{\"MessageErrorCode\":0,"
                + "\"MessageErrorDescription\":\"Success\",\"MobileNumber\":\"919876543210\",\"MessageId\":\"abc-1\"}]}";

        assertThat(adapter.send("+91-9876543210", DLT, TEXT, "R1")).isEqualTo("abc-1");
    }

    @Test
    void gatewayErrorCodeThrows() {
        answer = "{\"errorCode\":1013,\"errorDescription\":\"Invalid template id\",\"data\":null}";

        assertThatThrownBy(() -> adapter.send("9876543210", DLT, TEXT, "R1"))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("1013")
                .hasMessageContaining("Invalid template id");
        verify(callLog).log(eq("SMS"), any(), eq("R1"), eq(1), any(), any(), eq(200), eq("ERROR"), any(), anyLong());
    }

    @Test
    void perNumberErrorThrows() {
        answer = "{\"errorCode\":0,\"data\":[{\"messageErrorCode\":24,\"messageErrorDescription\":\"Number is DND\"}]}";

        assertThatThrownBy(() -> adapter.send("9876543210", DLT, TEXT, "R1"))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("DND");
    }

    @Test
    void placeholderTemplateIdIsNotSent() {
        assertThatThrownBy(() -> adapter.send("9876543210", "DLT-KFS-OTP-0001", TEXT, "R1"))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("not set");
        assertThat(requests).isEmpty();
        verify(callLog).log(eq("SMS"), any(), eq("R1"), eq(1), any(), any(), any(), eq("SKIPPED"), any(), anyLong());
    }

    @Test
    void httpErrorThrowsWithoutRetry() {
        status = 500;
        answer = "{\"message\":\"server down\"}";

        assertThatThrownBy(() -> adapter.send("9876543210", DLT, TEXT, "R1")).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("500");
        assertThat(requests).hasSize(1);
        verify(callLog).log(eq("SMS"), any(), eq("R1"), anyInt(), any(), any(), eq(500), eq("ERROR"), any(), anyLong());
    }

    @Test
    void hindiTextGoesAsUnicode() throws IOException {
        adapter.send("9876543210", DLT, "आपकी EMI Rs 5000 कल देय है - SecureEdge Bank", "R1");

        JsonNode b = body();
        assertThat(b.get("is_Unicode").asBoolean()).isTrue();
        assertThat(b.get("dataCoding").asInt()).isEqualTo(8);
    }

    @Test
    void normalisesIndianMobiles() {
        assertThat(Msg24x7SmsAdapter.normalise("9876543210")).isEqualTo("919876543210");
        assertThat(Msg24x7SmsAdapter.normalise("+91 98765 43210")).isEqualTo("919876543210");
        assertThat(Msg24x7SmsAdapter.normalise("09876543210")).isEqualTo("919876543210");
        assertThat(Msg24x7SmsAdapter.normalise("919876543210")).isEqualTo("919876543210");
        assertThatThrownBy(() -> Msg24x7SmsAdapter.normalise("12345")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void missingCredentialsFailAtStartUp() {
        assertThatThrownBy(() -> new Msg24x7SmsAdapter(props("", "key"), callLog, json))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("client-id");
        assertThatThrownBy(() -> new Msg24x7SmsAdapter(props("client", null), callLog, json))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("api-key");
    }

    // ------------------------------------------------------------------ delivery report and balance

    @Test
    void deliveryStatusSendsKeyAsQueryAndMapsStatus() {
        adapter = new Msg24x7SmsAdapter(props("client_test", "k/y+1="), callLog, json);
        answer = "{\"errorCode\":0,\"errorDescription\":\"Success\",\"data\":\"DELIVRD\"}";

        var r = adapter.deliveryStatus("MSG-123", "R1");

        assertThat(r.status()).isEqualTo(Delivery.DELIVERED);
        assertThat(r.detail()).isEqualTo("DELIVRD");
        assertThat(requests.get(0)).startsWith("GET /api/v2/MessageStatus?")
                .contains("ApiKey=k%2Fy%2B1%3D").contains("ClientId=client_test").contains("MessageId=MSG-123");
        ArgumentCaptor<String> req = ArgumentCaptor.forClass(String.class);
        verify(callLog).log(eq("SMS"), eq("status"), eq("R1"), eq(1), req.capture(), any(), eq(200), eq("DELIVERED"),
                any(), anyLong());
        assertThat(req.getValue()).doesNotContain("k/y+1=");
    }

    @Test
    void deliveryStatusReadsObjectAndJsonStringData() {
        answer = "{\"errorCode\":0,\"data\":[{\"MessageId\":\"M1\",\"Status\":\"UNDELIV\"}]}";
        assertThat(adapter.deliveryStatus("M1", "R1").status()).isEqualTo(Delivery.FAILED);

        answer = "{\"errorCode\":0,\"data\":\"{\\\"status\\\":\\\"Submitted\\\"}\"}";
        assertThat(adapter.deliveryStatus("M1", "R1").status()).isEqualTo(Delivery.PENDING);
    }

    @Test
    void deliveryStatusErrorIsUnknown() {
        answer = "{\"errorCode\":5,\"errorDescription\":\"Message not found\",\"data\":null}";
        assertThat(adapter.deliveryStatus("M1", "R1").status()).isEqualTo(Delivery.UNKNOWN);

        status = 500;
        assertThat(adapter.deliveryStatus("M1", "R1").status()).isEqualTo(Delivery.UNKNOWN);
    }

    @Test
    void gatewayWordsMapToStates() {
        assertThat(Msg24x7SmsAdapter.delivery("Delivered")).isEqualTo(Delivery.DELIVERED);
        assertThat(Msg24x7SmsAdapter.delivery("DELIVRD")).isEqualTo(Delivery.DELIVERED);
        assertThat(Msg24x7SmsAdapter.delivery("UNDELIVERED")).isEqualTo(Delivery.FAILED);
        assertThat(Msg24x7SmsAdapter.delivery("REJECTD")).isEqualTo(Delivery.FAILED);
        assertThat(Msg24x7SmsAdapter.delivery("DND Number")).isEqualTo(Delivery.FAILED);
        assertThat(Msg24x7SmsAdapter.delivery("Submitted")).isEqualTo(Delivery.PENDING);
        assertThat(Msg24x7SmsAdapter.delivery("Sent")).isEqualTo(Delivery.PENDING);
        assertThat(Msg24x7SmsAdapter.delivery("?")).isEqualTo(Delivery.UNKNOWN);
        assertThat(Msg24x7SmsAdapter.delivery(null)).isEqualTo(Delivery.UNKNOWN);
    }

    @Test
    void balancePicksSmsCredits() {
        answer = "{\"errorCode\":0,\"data\":[{\"productTypeName\":\"WhatsApp\",\"credits\":10},"
                + "{\"productTypeName\":\"SMS\",\"credits\":4523.5}]}";

        assertThat(adapter.balance()).isEqualTo(4523.5);
        assertThat(requests.get(0)).startsWith("GET /api/v2/Balance?");
    }

    @Test
    void balanceUnavailableIsNull() {
        answer = "{\"errorCode\":401,\"errorDescription\":\"Invalid key\"}";
        assertThat(adapter.balance()).isNull();
        status = 500;
        assertThat(adapter.balance()).isNull();
    }
}
