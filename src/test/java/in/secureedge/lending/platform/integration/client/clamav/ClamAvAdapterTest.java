package in.secureedge.lending.platform.integration.client.clamav;

import in.secureedge.lending.platform.integration.config.CircuitBreakerProperties;
import in.secureedge.lending.platform.integration.config.ClamAvProperties;
import in.secureedge.lending.platform.integration.service.ExternalCallGuard;
import io.micrometer.core.instrument.MeterRegistry;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.Mockito.mock;

import in.secureedge.lending.platform.integration.api.VirusScanPort.ScanResult;
import in.secureedge.lending.platform.integration.service.ApiCallLogger;
import java.io.DataInputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.junit.jupiter.api.Test;

/**
 * Protocol tests against a fake clamd (always run), plus real-engine tests that run only when a
 * clamd is listening (CLAMD_HOST/CLAMD_PORT, default localhost:3310).
 */
class ClamAvAdapterTest {

    /** Standard antivirus test string - harmless, detected by every engine. */
    static final String EICAR = "X5O!P%@AP[4\\PZX54(P^)7CC)7}$EICAR-STANDARD-ANTIVIRUS-TEST-FILE!$H+H*";
    private final ApiCallLogger log = mock(ApiCallLogger.class);

    @Test
    void openCircuitFailsClosedWithoutConnecting() throws Exception {
        int port;
        try (ServerSocket free = new ServerSocket(0)) {
            port = free.getLocalPort(); // closed again: nothing listens there
        }
        ExternalCallGuard guard = new ExternalCallGuard(
                new CircuitBreakerProperties(true, 50, 2, 2, Duration.ofSeconds(30), 1), (MeterRegistry) null);
        ClamAvAdapter scanner = new ClamAvAdapter(new ClamAvProperties("clamav", "127.0.0.1", port, Duration.ofSeconds(2)), log, guard);
        assertThat(scanner.scan(new byte[] {1}, "C1").clean()).isFalse();
        assertThat(scanner.scan(new byte[] {1}, "C2").clean()).isFalse();
        ScanResult paused = scanner.scan(new byte[] {1}, "C3");
        assertThat(paused.clean()).as("fails closed").isFalse();
        assertThat(paused.error()).isEqualTo("Virus scanner unavailable");
        org.mockito.Mockito.verify(log).log(org.mockito.ArgumentMatchers.eq("CLAMAV"), org.mockito.ArgumentMatchers.eq("INSTREAM"),
                org.mockito.ArgumentMatchers.eq("C3"), org.mockito.ArgumentMatchers.anyInt(), org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.eq("ERROR"),
                org.mockito.ArgumentMatchers.eq("Circuit open: scans paused after repeated failures"),
                org.mockito.ArgumentMatchers.anyLong());
    }

    @Test
    void parsesReplies() {
        assertThat(ClamAvAdapter.parse("stream: OK").clean()).isTrue();
        ScanResult bad = ClamAvAdapter.parse("stream: Win.Test.EICAR_HDB-1 FOUND");
        assertThat(bad.clean()).isFalse();
        assertThat(bad.signature()).isEqualTo("Win.Test.EICAR_HDB-1");
        assertThat(ClamAvAdapter.parse("INSTREAM size limit exceeded. ERROR").error()).isNotNull();
    }

    @Test
    void speaksInstreamProtocolWithChunks() throws Exception {
        try (ServerSocket server = new ServerSocket(0)) {
            Thread fake = new Thread(() -> {
                try (Socket s = server.accept()) {
                    DataInputStream in = new DataInputStream(s.getInputStream());
                    byte[] cmd = new byte[10];
                    in.readFully(cmd);
                    long total = 0;
                    int len;
                    while ((len = in.readInt()) > 0) {
                        in.readFully(new byte[len]);
                        total += len;
                    }
                    OutputStream out = s.getOutputStream();
                    String reply = new String(cmd, StandardCharsets.US_ASCII).equals("zINSTREAM\0") && total == 200_000
                            ? "stream: OK\0" : "stream: PROTOCOL-ERROR ERROR\0";
                    out.write(reply.getBytes(StandardCharsets.US_ASCII));
                } catch (Exception ignored) {
                    // test thread
                }
            });
            fake.start();
            ScanResult r = adapter("127.0.0.1", server.getLocalPort()).scan(new byte[200_000], "T1");
            fake.join(5000);
            assertThat(r.clean()).as("200 KB sent in 64 KB chunks + terminator").isTrue();
        }
    }

    @Test
    void failsClosedWhenScannerUnreachable() throws Exception {
        int freePort;
        try (ServerSocket s = new ServerSocket(0)) {
            freePort = s.getLocalPort();
        }
        ScanResult r = adapter("127.0.0.1", freePort).scan("hello".getBytes(), "T2");
        assertThat(r.clean()).isFalse();
        assertThat(r.error()).isEqualTo("Virus scanner unavailable");
    }

    @Test
    void realClamdDetectsEicarAndPassesCleanPdf() {
        String host = System.getenv().getOrDefault("CLAMD_HOST", "127.0.0.1");
        int port = Integer.parseInt(System.getenv().getOrDefault("CLAMD_PORT", "3310"));
        assumeTrue(reachable(host, port), "no clamd running - skipped");
        ClamAvAdapter real = adapter(host, port);

        ScanResult infected = real.scan(EICAR.getBytes(StandardCharsets.US_ASCII), "T3");
        assertThat(infected.clean()).isFalse();
        assertThat(infected.signature()).containsIgnoringCase("eicar");

        byte[] pdf = "%PDF-1.4\n1 0 obj<<>>endobj\ntrailer<<>>\n%%EOF".getBytes(StandardCharsets.US_ASCII);
        assertThat(real.scan(pdf, "T4").clean()).isTrue();
    }

    private ClamAvAdapter adapter(String host, int port) {
        return new ClamAvAdapter(new ClamAvProperties("clamav", host, port, Duration.ofSeconds(10)), log);
    }

    private static boolean reachable(String host, int port) {
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress(host, port), 500);
            return true;
        } catch (Exception e) {
            return false;
        }
    }
}
