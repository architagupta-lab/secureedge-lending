package in.secureedge.lending.platform.integration.client.frms;

import in.secureedge.lending.platform.integration.api.FrmsPort;
import in.secureedge.lending.platform.integration.service.ApiCallLogger;
import java.util.Locale;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Deterministic FRMS stand-in for dev / UAT. Driven by the LAST 4 DIGITS of the mobile number: 6666 hard hit (BLOCK),
 * 7777 needs a fraud officer's review (ALERT), 8888 FRMS outage (ERROR, exercises fail-open / fail-closed), anything else CLEAR.
 */
@Component
@ConditionalOnProperty(prefix = "secureedge.integration.frms", name = "mode", havingValue = "mock", matchIfMissing = true)
class MockFrmsAdapter implements FrmsPort {

    private static final String SYSTEM = "FRMS_MOCK";
    private static final String ENDPOINT = "frms/screen";

    private final ApiCallLogger log;

    MockFrmsAdapter(ApiCallLogger log) {
        this.log = log;
    }

    @Override
    public FrmsResult screen(FrmsRequest request) {
        String mobile = request.mobile() == null ? "" : request.mobile();
        String last4 = mobile.length() < 4 ? "" : mobile.substring(mobile.length() - 4);
        String masked = "{\"referenceId\":\"" + request.referenceId() + "\",\"subject\":\"masked\"}";
        if ("8888".equals(last4)) {
            Long id = log.log(SYSTEM, ENDPOINT, request.referenceId(), 1, masked, null, 503, "ERROR", "Simulated FRMS outage", 30);
            return new FrmsResult(Decision.ERROR, null, null, id, "FRMS is unavailable");
        }
        Decision d = switch (last4) {
            case "6666" -> Decision.BLOCK;
            case "7777" -> Decision.ALERT;
            default -> Decision.CLEAR;
        };
        int score = switch (d) {
            case BLOCK -> 95;
            case ALERT -> 65;
            default -> 10;
        };
        String caseRef = "FRMS-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT);
        String message = switch (d) {
            case BLOCK -> "Match on the fraud watch list";
            case ALERT -> "Possible match: fraud review needed";
            default -> null;
        };
        Long id = log.log(SYSTEM, ENDPOINT, request.referenceId(), 1, masked,
                "{\"decision\":\"" + d + "\",\"riskScore\":" + score + ",\"caseRef\":\"" + caseRef + "\"}", 200, d.name(), message, 25);
        return new FrmsResult(d, score, caseRef, id, message);
    }
}
