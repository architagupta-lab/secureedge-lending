package in.secureedge.lending.platform.integration.client.verifyedge;

import in.secureedge.lending.platform.integration.config.VerifyEdgeProperties;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import in.secureedge.lending.platform.integration.api.CheckResult;
import in.secureedge.lending.platform.integration.api.VerificationStatus;
import in.secureedge.lending.platform.integration.service.ApiCallLogger;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** Adapter behaviour against a real HTTP server: mapping, retry, timeout, 4xx, masking in logs. */
class VerifyEdgeHttpAdapterTest {

    private HttpServer server;
    private final AtomicInteger calls = new AtomicInteger();
    private final AtomicReference<Responder> responder = new AtomicReference<>();
    private final ApiCallLogger callLog = mock(ApiCallLogger.class);
    private VerifyEdgeHttpAdapter adapter;

    interface Responder { int status(int call); }
    private final AtomicReference<String> body = new AtomicReference<>("{}");

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", ex -> {
            int n = calls.incrementAndGet();
            ex.getRequestBody().readAllBytes();
            int status = responder.get().status(n);
            if (status == 0) { // simulate hang -> client read timeout
                try { Thread.sleep(1500); } catch (InterruptedException ignored) { }
                status = 200;
            }
            byte[] out = body.get().getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(status, out.length);
            ex.getResponseBody().write(out);
            ex.close();
        });
        server.start();
        when(callLog.log(any(), any(), any(), anyInt(), any(), any(), any(), any(), any(), anyLong())).thenReturn(77L);
        adapter = new VerifyEdgeHttpAdapter(new VerifyEdgeProperties("http",
                "http://127.0.0.1:" + server.getAddress().getPort(), "key", Duration.ofSeconds(2),
                Duration.ofMillis(800), 2, Duration.ofMillis(10)), callLog, new ObjectMapper());
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @Test
    void mapsSuccessfulPanResponse() {
        responder.set(n -> 200);
        body.set("{\"status\":\"VALID\",\"registeredName\":\"RAVI KUMAR\",\"txnId\":\"VE-1\"}");
        CheckResult r = adapter.verifyPan("ABCDE1234F", "Ravi Kumar", LocalDate.of(1990, 4, 12), "REF-1");
        assertThat(r.status()).isEqualTo(VerificationStatus.VERIFIED);
        assertThat(r.nameReturned()).isEqualTo("RAVI KUMAR");
        assertThat(r.vendorRef()).isEqualTo("VE-1");
        assertThat(r.apiLogId()).isEqualTo(77L);
        assertThat(calls.get()).isEqualTo(1);
    }

    @Test
    void mapsChequeOcrAndKeepsTheImageOutOfTheLog() {
        responder.set(n -> 200);
        body.set("{\"status\":\"SUCCESS\",\"accountNumber\":\"50100099995678\",\"ifsc\":\"sbin0001234\","
                + "\"accountHolderName\":\"ASHA VERMA\",\"chequeNumber\":\"000123\",\"txnId\":\"OCR-1\"}");
        byte[] image = "IMAGE-BYTES-ZZZ".getBytes(StandardCharsets.UTF_8);
        var r = adapter.ocrCheque(image, "image/jpeg", "Asha Verma", "REF-OCR");
        assertThat(r.status()).isEqualTo(VerificationStatus.VERIFIED);
        assertThat(r.accountNumber()).isEqualTo("50100099995678");
        assertThat(r.ifsc()).isEqualTo("SBIN0001234");
        assertThat(r.accountHolderName()).isEqualTo("ASHA VERMA");
        assertThat(r.chequeNumber()).isEqualTo("000123");
        assertThat(r.vendorRef()).isEqualTo("OCR-1");
        assertThat(r.readable()).isTrue();
        ArgumentCaptor<String> request = ArgumentCaptor.forClass(String.class);
        verify(callLog).log(any(), eq("/cheque/ocr"), any(), anyInt(), request.capture(), any(), any(), any(), any(), anyLong());
        assertThat(request.getValue()).contains("<15 bytes>").doesNotContain("SU1BR0U");
        // a VERIFIED read without a usable account is not a pass
        body.set("{\"status\":\"SUCCESS\",\"accountHolderName\":\"ASHA VERMA\"}");
        var partial = adapter.ocrCheque(image, "image/jpeg", "Asha Verma", "REF-OCR2");
        assertThat(partial.readable()).isFalse();
        assertThat(partial.toCheckResult().status()).isEqualTo(VerificationStatus.ERROR);
    }

    @Test
    void retriesOn5xxThenSucceeds() {
        responder.set(n -> n < 3 ? 503 : 200);
        body.set("{\"status\":\"VALID\",\"accountHolderName\":\"RAVI KUMAR\"}");
        CheckResult r = adapter.verifyBankAccount("123456789012", "SBIN0001234", "Ravi", "REF-2");
        assertThat(r.status()).isEqualTo(VerificationStatus.VERIFIED);
        assertThat(calls.get()).isEqualTo(3);
    }

    @Test
    void givesUpAfterRetriesWithError() {
        responder.set(n -> 500);
        CheckResult r = adapter.mobileToUpiName("9876543210", "Ravi", "REF-3");
        assertThat(r.status()).isEqualTo(VerificationStatus.ERROR);
        assertThat(calls.get()).isEqualTo(3); // 1 + 2 retries
    }

    @Test
    void readTimeoutCountsAsErrorAndIsRetried() {
        responder.set(n -> n == 1 ? 0 : 200);
        body.set("{\"status\":\"VALID\",\"upiName\":\"RAVI KUMAR\"}");
        CheckResult r = adapter.mobileToUpiName("9876543210", "Ravi", "REF-4");
        assertThat(r.status()).isEqualTo(VerificationStatus.VERIFIED);
        assertThat(calls.get()).isEqualTo(2);
    }

    @Test
    void clientErrorIsDefinitiveAndNotRetried() {
        responder.set(n -> 404);
        body.set("{\"message\":\"no such PAN\"}");
        CheckResult r = adapter.verifyPan("ABCDE1234F", "Ravi", null, "REF-5");
        assertThat(r.status()).isEqualTo(VerificationStatus.NOT_FOUND);
        assertThat(calls.get()).isEqualTo(1);
    }

    @Test
    void loggedRequestIsMasked() {
        responder.set(n -> 200);
        body.set("{\"status\":\"VALID\",\"accountHolderName\":\"R KUMAR\"}");
        adapter.verifyBankAccount("123456789012", "SBIN0001234", "Ravi", "REF-6");
        ArgumentCaptor<String> req = ArgumentCaptor.forClass(String.class);
        verify(callLog, atLeastOnce()).log(eq("VERIFYEDGE"), eq("/bank-account/verify"), eq("REF-6"), anyInt(),
                req.capture(), any(), any(), any(), isNull(), anyLong());
        assertThat(req.getValue()).doesNotContain("123456789012").contains("XXXXXXXX9012");
    }
}
