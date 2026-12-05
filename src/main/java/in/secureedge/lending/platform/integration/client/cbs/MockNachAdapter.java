package in.secureedge.lending.platform.integration.client.cbs;

import in.secureedge.lending.platform.integration.api.NachPort;
import in.secureedge.lending.platform.integration.service.ApiCallLogger;
import java.math.BigDecimal;
import java.time.LocalDate;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Development sponsor bank: accepts presentations; responses are posted to the response API by ops / tests. */
@Component
@ConditionalOnProperty(prefix = "secureedge.integration.nach", name = "mode", havingValue = "mock", matchIfMissing = true)
class MockNachAdapter implements NachPort {

    private final ApiCallLogger log;

    MockNachAdapter(ApiCallLogger log) {
        this.log = log;
    }

    @Override
    public String present(String presentationRef, String umrn, BigDecimal amount, LocalDate settlementDate) {
        String ack = "ACK-" + presentationRef;
        log.log("NACH_MOCK", "present", presentationRef, 1, "{\"umrn\":\"" + umrn + "\",\"amount\":" + amount + "}",
                "{\"ack\":\"" + ack + "\"}", 200, "OK", null, 20);
        return ack;
    }
}
