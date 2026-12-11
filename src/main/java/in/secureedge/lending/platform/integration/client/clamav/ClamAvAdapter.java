package in.secureedge.lending.platform.integration.client.clamav;

import in.secureedge.lending.platform.integration.config.ClamAvProperties;

import in.secureedge.lending.platform.integration.api.VirusScanPort;
import in.secureedge.lending.platform.integration.service.ApiCallLogger;
import in.secureedge.lending.platform.integration.service.ExternalCallGuard;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * clamd client using the INSTREAM protocol over TCP:
 * {@code zINSTREAM\0}, then chunks of [4-byte big-endian length][data], then a zero-length chunk.
 * Reply: {@code stream: OK} or {@code stream: <Signature> FOUND}. Fails CLOSED: any error = not clean.
 */
@Component
@ConditionalOnProperty(prefix = "secureedge.integration.antivirus", name = "mode", havingValue = "clamav",
        matchIfMissing = true)
class ClamAvAdapter implements VirusScanPort {

    private static final Logger log = LoggerFactory.getLogger(ClamAvAdapter.class);
    private static final int CHUNK = 64 * 1024;

    private final ClamAvProperties props;
    private final ApiCallLogger callLog;
    private final ExternalCallGuard guard;

    ClamAvAdapter(ClamAvProperties props, ApiCallLogger callLog) {
        this(props, callLog, ExternalCallGuard.defaults());
    }

    @org.springframework.beans.factory.annotation.Autowired
    ClamAvAdapter(ClamAvProperties props, ApiCallLogger callLog, ExternalCallGuard guard) {
        this.props = props;
        this.callLog = callLog;
        this.guard = guard;
    }

    @Override
    public ScanResult scan(byte[] content, String referenceId) {
        long start = System.nanoTime();
        CircuitBreaker breaker = guard.breaker("CLAMAV");
        if (!guard.permit(breaker)) {
            callLog.log("CLAMAV", "INSTREAM", referenceId, 1, "{\"bytes\":" + content.length + "}", null, null, "ERROR",
                    "Circuit open: scans paused after repeated failures", 0);
            return new ScanResult(false, null, "clamav", "Virus scanner unavailable");
        }
        try (Socket socket = new Socket()) {
            int timeout = (int) props.timeout().toMillis();
            socket.connect(new InetSocketAddress(props.host(), props.port()), timeout);
            socket.setSoTimeout(timeout);
            DataOutputStream out = new DataOutputStream(socket.getOutputStream());
            out.write("zINSTREAM\0".getBytes(StandardCharsets.US_ASCII));
            for (int off = 0; off < content.length; off += CHUNK) {
                int len = Math.min(CHUNK, content.length - off);
                out.writeInt(len);
                out.write(content, off, len);
            }
            out.writeInt(0);
            out.flush();
            String reply = readReply(socket.getInputStream());
            guard.success(breaker, System.nanoTime() - start);
            long ms = (System.nanoTime() - start) / 1_000_000;
            ScanResult result = parse(reply);
            callLog.log("CLAMAV", "INSTREAM", referenceId, 1, "{\"bytes\":" + content.length + "}",
                    "{\"reply\":\"" + reply.replace("\"", "'") + "\"}", null,
                    result.clean() ? "CLEAN" : result.error() == null ? "INFECTED" : "ERROR", result.error(), ms);
            return result;
        } catch (IOException e) {
            guard.failure(breaker, System.nanoTime() - start, e);
            long ms = (System.nanoTime() - start) / 1_000_000;
            log.error("Virus scanner unreachable at {}:{} - {}", props.host(), props.port(), e.toString());
            callLog.log("CLAMAV", "INSTREAM", referenceId, 1, "{\"bytes\":" + content.length + "}", null, null,
                    "ERROR", e.getClass().getSimpleName() + ": " + e.getMessage(), ms);
            return new ScanResult(false, null, "clamav", "Virus scanner unavailable");
        }
    }

    static ScanResult parse(String reply) {
        String r = reply.trim();
        if (r.endsWith("OK")) {
            return new ScanResult(true, null, "clamav", null);
        }
        if (r.endsWith("FOUND")) {
            String sig = r.substring(r.indexOf(':') + 1, r.length() - "FOUND".length()).trim();
            return new ScanResult(false, sig, "clamav", null);
        }
        return new ScanResult(false, null, "clamav", "Unexpected scanner reply: " + r);
    }

    private static String readReply(InputStream in) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        int b;
        while ((b = in.read()) != -1 && b != 0) {
            buf.write(b);
        }
        return buf.toString(StandardCharsets.US_ASCII);
    }
}
