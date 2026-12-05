package in.secureedge.lending.platform.integration.client.clamav;

import in.secureedge.lending.platform.integration.api.VirusScanPort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Developer-laptop stand-in when no clamd is running (ANTIVIRUS_MODE=none). Still blocks the EICAR
 * test string so the "infected upload" path can be exercised. Never allowed in prod (see application-prod.yml).
 */
@Component
@ConditionalOnProperty(prefix = "secureedge.integration.antivirus", name = "mode", havingValue = "none")
class NoOpVirusScanAdapter implements VirusScanPort {

    private static final Logger log = LoggerFactory.getLogger(NoOpVirusScanAdapter.class);
    private static final String EICAR_MARKER = "EICAR-STANDARD-ANTIVIRUS-TEST-FILE";

    NoOpVirusScanAdapter() {
        log.warn("Antivirus scanning is DISABLED (secureedge.integration.antivirus.mode=none). Development only.");
    }

    @Override
    public ScanResult scan(byte[] content, String referenceId) {
        if (new String(content, java.nio.charset.StandardCharsets.ISO_8859_1).contains(EICAR_MARKER)) {
            return new ScanResult(false, "Eicar-Test-Signature (no-op scanner)", "none", null);
        }
        return new ScanResult(true, null, "none", null);
    }
}
