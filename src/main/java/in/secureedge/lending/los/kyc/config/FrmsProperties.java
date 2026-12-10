package in.secureedge.lending.los.kyc.config;

import java.util.Locale;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * FRMS screening (task 41). {@code failureMode}: what happens when FRMS gives no answer. {@code closed} (default): the
 * check goes to officer review, so nobody is cleared unscreened. {@code open}: the check passes and the message says it was not
 * screened. A hard hit (BLOCK) or an alert is never affected by this setting.
 */
@ConfigurationProperties(prefix = "secureedge.kyc.frms")
public record FrmsProperties(Boolean autoScreen, String failureMode) {

    public FrmsProperties {
        autoScreen = autoScreen == null || autoScreen;
        failureMode = failureMode == null || failureMode.isBlank() ? "closed" : failureMode.trim().toLowerCase(Locale.ROOT);
        if (!failureMode.equals("open") && !failureMode.equals("closed")) {
            throw new IllegalStateException("secureedge.kyc.frms.failure-mode must be 'open' or 'closed'");
        }
    }

    public boolean failOpen() {
        return "open".equals(failureMode);
    }
}
