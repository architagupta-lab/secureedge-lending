package in.secureedge.lending.platform.integration.client.verifyedge;

import in.secureedge.lending.platform.integration.config.VerifyEdgeProperties;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import in.secureedge.lending.platform.integration.api.CheckResult;
import in.secureedge.lending.platform.integration.api.VerificationStatus;
import in.secureedge.lending.platform.integration.config.CircuitBreakerProperties;
import in.secureedge.lending.platform.integration.service.ApiCallLogger;
import in.secureedge.lending.platform.integration.service.ExternalCallGuard;
import io.micrometer.core.instrument.MeterRegistry;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/**
 * Adapter against a real local HTTP server that answers like Verify Edge (https://verify.secureedge.in/docs):
 * paths, headers, response mapping, PAN Plus -> UTI fallback, retries, 4xx handling and log masking.
 */
class VerifyEdgeHttpAdapterTest {

    /** One scripted answer: HTTP status (0 = hang past the read timeout, then 200) and JSON body. */
    record Answer(int status, String body) {
    }

    private HttpServer server;
    private final Map<String, List<Answer>> script = new ConcurrentHashMap<>();
    private final Map<String, AtomicInteger> calls = new ConcurrentHashMap<>();
    private final List<String> requests = new CopyOnWriteArrayList<>();
    private final List<String> headers = new CopyOnWriteArrayList<>();
    private final ApiCallLogger callLog = mock(ApiCallLogger.class);
    private VerifyEdgeHttpAdapter adapter;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", ex -> {
            String path = ex.getRequestURI().getPath();
            int n = calls.computeIfAbsent(path, k -> new AtomicInteger()).incrementAndGet();
            requests.add(path + " " + new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            headers.add(ex.getRequestHeaders().getFirst("client-id") + "|" + ex.getRequestHeaders().getFirst("x-api-key"));
            List<Answer> answers = script.getOrDefault(path, List.of(new Answer(404, "{\"message\":\"no route\"}")));
            Answer a = answers.get(Math.min(n, answers.size()) - 1);
            int status = a.status();
            if (status == 0) {
                try {
                    Thread.sleep(1500);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
                status = 200;
            }
            byte[] out = a.body().getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(status, out.length);
            ex.getResponseBody().write(out);
            ex.close();
        });
        server.start();
        when(callLog.log(any(), any(), any(), anyInt(), any(), any(), any(), any(), any(), anyLong())).thenReturn(77L);
        adapter = new VerifyEdgeHttpAdapter(new VerifyEdgeProperties("http",
                "http://127.0.0.1:" + server.getAddress().getPort(), "client_test", "secret_test",
                Duration.ofSeconds(2), Duration.ofMillis(800), 2, Duration.ofMillis(10)), callLog, new ObjectMapper());
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private void on(String path, Answer... answers) {
        script.put(path, List.of(answers));
    }

    private int calls(String path) {
        return calls.getOrDefault(path, new AtomicInteger()).get();
    }

    private static Answer ok(String json) {
        return new Answer(200, json);
    }

    // ------------------------------------------------------------------ PAN

    @Test
    void panPlusReturnsRegisteredNameAndSendsBothAuthHeaders() {
        on(VerifyEdgeHttpAdapter.PAN_PLUS, ok("""
                {"status":"TXN","message":"Success","transaction_id":"VE-1",
                 "data":{"pan":"ABCDE1234F","name":"RAVI KUMAR","dob":"1990-04-12","pan_status":"VALID"}}"""));
        CheckResult r = adapter.verifyPan("ABCDE1234F", "Ravi Kumar", LocalDate.of(1990, 4, 12), "REF-1");
        assertThat(r.status()).isEqualTo(VerificationStatus.VERIFIED);
        assertThat(r.nameReturned()).isEqualTo("RAVI KUMAR");
        assertThat(r.vendorRef()).isEqualTo("VE-1");
        assertThat(r.apiLogId()).isEqualTo(77L);
        assertThat(requests.get(0)).startsWith("/execute/pan-plus ").contains("\"pan_number\":\"ABCDE1234F\"");
        assertThat(headers.get(0)).isEqualTo("client_test|secret_test");
        assertThat(calls(VerifyEdgeHttpAdapter.UTI_PAN)).isZero();
    }

    @Test
    void mapsChequeOcrAndKeepsTheImageOutOfTheLog() {
        on(VerifyEdgeHttpAdapter.CHEQUE_OCR, ok("""
                {"status":"TXN","message":"Success","transaction_id":"OCR-1",
                 "data":{"account_number":"50100099995678","ifsc_code":"sbin0001234","account_holder_name":"ASHA VERMA",
                         "cheque_number":"000123"}}"""));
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
        verify(callLog).log(any(), eq(VerifyEdgeHttpAdapter.CHEQUE_OCR), any(), anyInt(), request.capture(), any(), any(), any(),
                any(), anyLong());
        assertThat(request.getValue()).contains("<15 bytes>").doesNotContain("SU1BR0U");
        // a VERIFIED read without a usable account is not a pass
        on(VerifyEdgeHttpAdapter.CHEQUE_OCR, ok("{\"status\":\"TXN\",\"data\":{\"account_holder_name\":\"ASHA VERMA\"}}"));
        var partial = adapter.ocrCheque(image, "image/jpeg", "Asha Verma", "REF-OCR2");
        assertThat(partial.readable()).isFalse();
        assertThat(partial.toCheckResult().status()).isEqualTo(VerificationStatus.ERROR);
    }


    @Test
    void panPlusDownFallsBackToUti() {
        on(VerifyEdgeHttpAdapter.PAN_PLUS, new Answer(502, "{\"status\":\"ERR\",\"message\":\"upstream\"}"));
        on(VerifyEdgeHttpAdapter.UTI_PAN, ok("""
                {"status":"TXN","verified":true,"code":200,"sub_code":"SUCCESS","transaction_id":"UTI-9",
                 "data":{"pan_status":"VALID","name_match":true,"dob_match":true}}"""));
        CheckResult r = adapter.verifyPan("ABCDE1234F", "Ravi Kumar", LocalDate.of(1990, 4, 12), "REF-2");
        assertThat(calls(VerifyEdgeHttpAdapter.PAN_PLUS)).isEqualTo(3); // 1 + 2 retries
        assertThat(calls(VerifyEdgeHttpAdapter.UTI_PAN)).isEqualTo(1);
        assertThat(r.status()).isEqualTo(VerificationStatus.VERIFIED);
        assertThat(r.nameReturned()).isEqualTo("Ravi Kumar"); // name matched -> our own name, scored 100
        assertThat(r.vendorRef()).isEqualTo("UTI-9");
        assertThat(r.message()).contains("UTI");
        assertThat(requests.get(3)).contains("\"cardName\":\"Ravi Kumar\"").contains("\"dob\":\"1990-04-12\"");
    }

    @Test
    void panPlusErrStatusAlsoFallsBackAndUtiNameMismatchReturnsNoName() {
        on(VerifyEdgeHttpAdapter.PAN_PLUS, ok("{\"status\":\"ERR\",\"message\":\"Service unavailable\",\"data\":{}}"));
        on(VerifyEdgeHttpAdapter.UTI_PAN, ok("""
                {"status":"TXN","verified":true,"data":{"pan_status":"VALID","name_match":false,"dob_match":true}}"""));
        CheckResult r = adapter.verifyPan("ABCDE1234F", "Ravi Kumar", null, "REF-3");
        assertThat(r.status()).isEqualTo(VerificationStatus.VERIFIED);
        assertThat(r.nameReturned()).isNull(); // KYC scores 0 -> FAILED (officer can override)
    }

    @Test
    void panNotFoundIsDefinitiveWithoutFallback() {
        on(VerifyEdgeHttpAdapter.PAN_PLUS, ok("{\"status\":\"NOT_FOUND\",\"message\":\"PAN not found\",\"data\":{}}"));
        CheckResult r = adapter.verifyPan("ABCDE1234F", "Ravi", null, "REF-4");
        assertThat(r.status()).isEqualTo(VerificationStatus.NOT_FOUND);
        assertThat(calls(VerifyEdgeHttpAdapter.UTI_PAN)).isZero();
    }

    @Test
    void invalidPanStatusIsInvalid() {
        on(VerifyEdgeHttpAdapter.PAN_PLUS, ok("{\"status\":\"TXN\",\"data\":{\"name\":\"RAVI\",\"pan_status\":\"DEACTIVATED\"}}"));
        CheckResult r = adapter.verifyPan("ABCDE1234F", "Ravi", null, "REF-5");
        assertThat(r.status()).isEqualTo(VerificationStatus.INVALID);
        assertThat(r.message()).contains("DEACTIVATED");
    }

    @Test
    void bothPanServicesDownIsError() {
        on(VerifyEdgeHttpAdapter.PAN_PLUS, new Answer(500, "{}"));
        on(VerifyEdgeHttpAdapter.UTI_PAN, new Answer(502, "{}"));
        CheckResult r = adapter.verifyPan("ABCDE1234F", "Ravi", null, "REF-6");
        assertThat(r.status()).isEqualTo(VerificationStatus.ERROR); // KYC -> REVIEW (manual check)
        assertThat(calls(VerifyEdgeHttpAdapter.UTI_PAN)).isEqualTo(3);
    }

    // ------------------------------------------------------------------ UPI


    @Test
    void upiNameFromFirstValidVpa() {
        on(VerifyEdgeHttpAdapter.UPI_DIRECTORY, ok("""
                {"status":"TXN","data":{"mobile":"9876543210","upi_list":["ravi@okold","ravi@ybl"]}}"""));
        on(VerifyEdgeHttpAdapter.UPI_VERIFY,
                ok("{\"status\":\"TXN\",\"data\":{\"vpa\":\"ravi@okold\",\"name\":null,\"is_valid\":false}}"),
                ok("{\"status\":\"TXN\",\"transaction_id\":\"U-2\",\"data\":{\"vpa\":\"ravi@ybl\",\"name\":\"RAVI KUMAR\",\"is_valid\":true}}"));
        CheckResult r = adapter.mobileToUpiName("9876543210", "Ravi", "REF-7");
        assertThat(r.status()).isEqualTo(VerificationStatus.VERIFIED);
        assertThat(r.nameReturned()).isEqualTo("RAVI KUMAR");
        assertThat(r.vendorRef()).isEqualTo("U-2");
        assertThat(requests.get(0)).contains("\"mobile_number\":\"9876543210\"");
        assertThat(requests.get(2)).contains("\"vpa\":\"ravi@ybl\"");
    }

    @Test
    void noUpiForMobileIsNotFound() {
        on(VerifyEdgeHttpAdapter.UPI_DIRECTORY, ok("{\"status\":\"TXN\",\"data\":{\"mobile\":\"9876543210\",\"upi_list\":[]}}"));
        CheckResult r = adapter.mobileToUpiName("9876543210", "Ravi", "REF-8");
        assertThat(r.status()).isEqualTo(VerificationStatus.NOT_FOUND);
        assertThat(calls(VerifyEdgeHttpAdapter.UPI_VERIFY)).isZero();
    }

    @Test
    void readTimeoutIsRetried() {
        on(VerifyEdgeHttpAdapter.UPI_DIRECTORY, new Answer(0, "{}"),
                ok("{\"status\":\"TXN\",\"data\":{\"upi_list\":[\"ravi@ybl\"]}}"));
        on(VerifyEdgeHttpAdapter.UPI_VERIFY, ok("{\"status\":\"TXN\",\"data\":{\"name\":\"RAVI KUMAR\",\"is_valid\":true}}"));
        CheckResult r = adapter.mobileToUpiName("9876543210", "Ravi", "REF-9");
        assertThat(r.status()).isEqualTo(VerificationStatus.VERIFIED);
        assertThat(calls(VerifyEdgeHttpAdapter.UPI_DIRECTORY)).isEqualTo(2);
    }

    // ------------------------------------------------------------------ bank account / IFSC

    @Test
    void pennyDropReadsLiveResponseShape() {
        on(VerifyEdgeHttpAdapter.BANK_ACCOUNT, ok("""
                {"status":"TXN","verified":true,"code":200,"sub_code":"SUCCESS","transaction_id":"PD-1",
                 "data":{"active":"yes","reason":"success","beneficiary_name":"TEST USER","beneficiary_ifsc":"INDB0001055"}}"""));
        CheckResult r = adapter.verifyBankAccount("123456789012", "INDB0001055", "Test User", "REF-10");
        assertThat(r.status()).isEqualTo(VerificationStatus.VERIFIED);
        assertThat(r.nameReturned()).isEqualTo("TEST USER");
        assertThat(r.vendorRef()).isEqualTo("PD-1");
        assertThat(requests.get(0)).contains("\"account_number\":\"123456789012\"").contains("\"ifsc\":\"INDB0001055\"");
    }

    @Test
    void pennyDropReadsDocumentedShapeAndClosedAccountIsInvalid() {
        on(VerifyEdgeHttpAdapter.BANK_ACCOUNT,
                ok("{\"status\":\"TXN\",\"data\":{\"account_exists\":true,\"name_at_bank\":\"R KUMAR\",\"ifsc\":\"SBIN0001234\"}}"),
                ok("{\"status\":\"TXN\",\"verified\":false,\"data\":{\"active\":\"no\",\"reason\":\"Account closed\"}}"));
        CheckResult ok = adapter.verifyBankAccount("123456789012", "SBIN0001234", "Ravi", "REF-11");
        assertThat(ok.status()).isEqualTo(VerificationStatus.VERIFIED);
        assertThat(ok.nameReturned()).isEqualTo("R KUMAR");
        CheckResult closed = adapter.verifyBankAccount("123456789012", "SBIN0001234", "Ravi", "REF-12");
        assertThat(closed.status()).isEqualTo(VerificationStatus.INVALID);
        assertThat(closed.message()).contains("Account closed");
    }

    @Test
    void ifscLookupReturnsBankAndBranch() {
        on(VerifyEdgeHttpAdapter.IFSC, ok("""
                {"status":"TXN","verified":true,"data":{"ifsc":"INDB0006628","bank":"INDUSIND BANK","branch":"VIBHUTI KHAND"}}"""));
        CheckResult r = adapter.lookupIfsc("INDB0006628", "REF-13");
        assertThat(r.status()).isEqualTo(VerificationStatus.VERIFIED);
        assertThat(r.nameReturned()).isEqualTo("INDUSIND BANK - VIBHUTI KHAND");
        assertThat(requests.get(0)).startsWith("/execute/ifsc-lookup ").contains("\"ifsc\":\"INDB0006628\"");
    }

    // ------------------------------------------------------------------ cheque OCR

    @Test
    void chequeOcrUploadsTheImageAndReadsTheDocumentedResponse() {
        on(VerifyEdgeHttpAdapter.CHEQUE_OCR, ok("""
                {"status":"TXN","message":"OCR data fetched successfully","transaction_id":"OCR-1",
                 "data":{"cheque_number":"000123","account_number":"12345678901234","ifsc":"hdfc0001234",
                         "micr_code":"110240002","bank_name":"HDFC Bank","payee_name":"Rahul Kumar Sharma"}}"""));
        byte[] image = "IMAGE-BYTES-ZZZ".getBytes(StandardCharsets.UTF_8);
        var r = adapter.ocrCheque(image, "image/jpeg", "Rahul", "REF-OCR");
        assertThat(r.status()).isEqualTo(VerificationStatus.VERIFIED);
        assertThat(r.accountNumber()).isEqualTo("12345678901234");
        assertThat(r.ifsc()).isEqualTo("HDFC0001234");
        assertThat(r.accountHolderName()).isEqualTo("Rahul Kumar Sharma");
        assertThat(r.chequeNumber()).isEqualTo("000123");
        assertThat(r.vendorRef()).isEqualTo("OCR-1");
        assertThat(r.readable()).isTrue();
        assertThat(requests.get(0)).startsWith("/execute/document-ocr/cheque ")
                .contains("name=\"cheque_image\"").contains("filename=\"cheque.jpeg\"").contains("IMAGE-BYTES-ZZZ");
        assertThat(headers.get(0)).isEqualTo("client_test|secret_test");
        ArgumentCaptor<String> req = ArgumentCaptor.forClass(String.class);
        verify(callLog).log(eq("VERIFYEDGE"), eq(VerifyEdgeHttpAdapter.CHEQUE_OCR), eq("REF-OCR"), anyInt(), req.capture(), any(), any(),
                any(), any(), anyLong());
        assertThat(req.getValue()).contains("<15 bytes>").doesNotContain("IMAGE-BYTES");
    }

    @Test
    void chequeOcrReadsTheLiveResponseShapeAndAPartialReadIsNotAPass() {
        on(VerifyEdgeHttpAdapter.CHEQUE_OCR,
                ok("""
                {"status":"TXN","message":"Success","data":{"document_type":"cheque","bank_name":"Indusind Bank",
                 "ifsc_code":"INDB0000563","account_number":"100286071746","account_holder":null,"cheque_number":"199366"}}"""),
                ok("{\"status\":\"TXN\",\"data\":{\"bank_name\":\"X\",\"ifsc_code\":\"INDB0000563\"}}"));
        var live = adapter.ocrCheque(new byte[] {1, 2, 3}, "image/png", null, "REF-OCR2");
        assertThat(live.status()).isEqualTo(VerificationStatus.VERIFIED);
        assertThat(live.ifsc()).isEqualTo("INDB0000563");
        assertThat(live.accountNumber()).isEqualTo("100286071746");
        assertThat(live.accountHolderName()).isNull();
        assertThat(live.readable()).isTrue();
        var partial = adapter.ocrCheque(new byte[] {1, 2, 3}, "image/png", null, "REF-OCR3");
        assertThat(partial.readable()).isFalse();
        assertThat(partial.toCheckResult().status()).isEqualTo(VerificationStatus.ERROR);
    }

    @Test
    void chequeOcrDoesNotSendAPdfOrAFileOver5Mb() {
        var pdf = adapter.ocrCheque("%PDF-1.4".getBytes(StandardCharsets.US_ASCII), "application/pdf", null, "REF-OCR4");
        assertThat(pdf.status()).isEqualTo(VerificationStatus.ERROR);
        assertThat(pdf.message()).contains("JPG, PNG or WEBP");
        var big = adapter.ocrCheque(new byte[VerifyEdgeHttpAdapter.OCR_MAX_BYTES + 1], "image/jpeg", null, "REF-OCR5");
        assertThat(big.status()).isEqualTo(VerificationStatus.ERROR);
        assertThat(calls(VerifyEdgeHttpAdapter.CHEQUE_OCR)).isZero(); // nothing billed
    }

    // ------------------------------------------------------------------ errors

    @Test
    void clientErrorsAreNotRetriedAndOurProblemsAreErrorNotInvalid() {
        on(VerifyEdgeHttpAdapter.IFSC, new Answer(404, "{\"message\":\"IFSC not found\"}"));
        assertThat(adapter.lookupIfsc("XXXX0000000", "R").status()).isEqualTo(VerificationStatus.NOT_FOUND);
        assertThat(calls(VerifyEdgeHttpAdapter.IFSC)).isEqualTo(1);

        on(VerifyEdgeHttpAdapter.BANK_ACCOUNT, new Answer(401, "{\"status\":\"ERR\",\"message\":\"Invalid credentials\"}"));
        assertThat(adapter.verifyBankAccount("1", "SBIN0001234", "R", "R").status()).isEqualTo(VerificationStatus.ERROR);
        assertThat(calls(VerifyEdgeHttpAdapter.BANK_ACCOUNT)).isEqualTo(1);

        on(VerifyEdgeHttpAdapter.UPI_DIRECTORY, new Answer(400, "{\"status\":\"ERR\",\"message\":\"Insufficient balance\"}"));
        assertThat(adapter.mobileToUpiName("9876543210", "R", "R").status()).isEqualTo(VerificationStatus.ERROR);

        on(VerifyEdgeHttpAdapter.PAN_PLUS, new Answer(400, "{\"status\":\"ERR\",\"message\":\"Invalid PAN format\"}"));
        assertThat(adapter.verifyPan("BAD", "R", null, "R").status()).isEqualTo(VerificationStatus.INVALID);
        assertThat(calls(VerifyEdgeHttpAdapter.UTI_PAN)).isZero();
    }

    @Test
    void busy429IsRetried() {
        on(VerifyEdgeHttpAdapter.IFSC, new Answer(429, "{\"message\":\"request in progress\"}"),
                ok("{\"status\":\"TXN\",\"data\":{\"bank\":\"SBI\",\"branch\":\"MAIN\"}}"));
        CheckResult r = adapter.lookupIfsc("SBIN0001234", "REF-14");
        assertThat(r.status()).isEqualTo(VerificationStatus.VERIFIED);
        assertThat(calls(VerifyEdgeHttpAdapter.IFSC)).isEqualTo(2);
    }

    @Test
    void loggedRequestIsMasked() {
        on(VerifyEdgeHttpAdapter.BANK_ACCOUNT, ok("{\"status\":\"TXN\",\"data\":{\"account_exists\":true,\"name_at_bank\":\"R KUMAR\"}}"));
        adapter.verifyBankAccount("123456789012", "SBIN0001234", "Ravi", "REF-15");
        ArgumentCaptor<String> req = ArgumentCaptor.forClass(String.class);
        verify(callLog, atLeastOnce()).log(eq("VERIFYEDGE"), eq(VerifyEdgeHttpAdapter.BANK_ACCOUNT), eq("REF-15"), anyInt(),
                req.capture(), any(), any(), any(), any(), anyLong());
        assertThat(req.getValue()).doesNotContain("123456789012").contains("XXXXXXXX9012");
    }

    // ------------------------------------------------------------------ circuit breaker (task 45)

    private VerifyEdgeHttpAdapter withBreaker(int window) {
        ExternalCallGuard guard = new ExternalCallGuard(
                new CircuitBreakerProperties(true, 50, window, window, Duration.ofMillis(400), 1), (MeterRegistry) null);
        return new VerifyEdgeHttpAdapter(new VerifyEdgeProperties("http", "http://127.0.0.1:" + server.getAddress().getPort(),
                "client_test", "secret_test", Duration.ofSeconds(2), Duration.ofMillis(800), 0, Duration.ofMillis(10)),
                callLog, new ObjectMapper(), guard);
    }

    @Test
    void openCircuitStopsCallingAFailingVendorAndClosesAgainWhenItRecovers() throws Exception {
        VerifyEdgeHttpAdapter strict = withBreaker(4);
        on(VerifyEdgeHttpAdapter.IFSC, new Answer(503, "{\"message\":\"down\"}"));
        for (int i = 0; i < 4; i++) {
            assertThat(strict.lookupIfsc("SBIN0001234", "R" + i).status()).isEqualTo(VerificationStatus.ERROR);
        }
        assertThat(calls(VerifyEdgeHttpAdapter.IFSC)).isEqualTo(4);

        CheckResult paused = strict.lookupIfsc("SBIN0001234", "R-open");
        assertThat(paused.status()).as("answered without calling the vendor").isEqualTo(VerificationStatus.ERROR);
        assertThat(calls(VerifyEdgeHttpAdapter.IFSC)).isEqualTo(4);
        verify(callLog).log(eq("VERIFYEDGE"), eq(VerifyEdgeHttpAdapter.IFSC), eq("R-open"), anyInt(), any(), any(), any(), eq("ERROR"),
                eq("Circuit open: calls paused after repeated failures"), anyLong());

        Thread.sleep(500); // wait-in-open is 400 ms: the next call is a trial and the vendor is healthy again
        on(VerifyEdgeHttpAdapter.IFSC, ok("{\"status\":\"TXN\",\"data\":{\"bank\":\"State Bank of India\"}}"));
        assertThat(strict.lookupIfsc("SBIN0001234", "R-trial").status()).isEqualTo(VerificationStatus.VERIFIED);
        assertThat(strict.lookupIfsc("SBIN0001234", "R-closed").status()).isEqualTo(VerificationStatus.VERIFIED);
        assertThat(calls(VerifyEdgeHttpAdapter.IFSC)).isEqualTo(6);
    }

    @Test
    void answersFromTheVendorNeverOpenTheCircuit() {
        VerifyEdgeHttpAdapter strict = withBreaker(4);
        on(VerifyEdgeHttpAdapter.IFSC, new Answer(404, "{\"message\":\"IFSC not found\"}"));
        for (int i = 0; i < 8; i++) {
            assertThat(strict.lookupIfsc("SBIN0009999", "N" + i).status()).isEqualTo(VerificationStatus.NOT_FOUND);
        }
        assertThat(calls(VerifyEdgeHttpAdapter.IFSC)).as("every call reached the vendor").isEqualTo(8);
    }

    @Test
    void panFallsBackToUtiAtOnceWhenPanPlusIsPaused() {
        VerifyEdgeHttpAdapter strict = withBreaker(2);
        on(VerifyEdgeHttpAdapter.PAN_PLUS, new Answer(500, "{}"));
        on(VerifyEdgeHttpAdapter.UTI_PAN, ok("{\"status\":\"TXN\",\"data\":{\"pan_status\":\"VALID\",\"name_match\":true,\"dob_match\":true}}"));
        strict.verifyPan("ABCDE1234F", "Ravi Kumar", LocalDate.of(1990, 4, 12), "P1");
        strict.verifyPan("ABCDE1234F", "Ravi Kumar", LocalDate.of(1990, 4, 12), "P2");
        assertThat(calls(VerifyEdgeHttpAdapter.PAN_PLUS)).isEqualTo(2);

        CheckResult r = strict.verifyPan("ABCDE1234F", "Ravi Kumar", LocalDate.of(1990, 4, 12), "P3");
        assertThat(calls(VerifyEdgeHttpAdapter.PAN_PLUS)).as("PAN Plus is paused, not called").isEqualTo(2);
        assertThat(calls(VerifyEdgeHttpAdapter.UTI_PAN)).isEqualTo(3);
        assertThat(r.status()).isEqualTo(VerificationStatus.VERIFIED);
    }
}
