package in.secureedge.lending.platform.integration.client.mandate;

import in.secureedge.lending.platform.integration.api.MandatePort;
import in.secureedge.lending.platform.integration.service.ApiCallLogger;
import in.secureedge.lending.platform.integration.client.PayloadMasker;
import java.math.BigDecimal;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Development mandate registration: ACTIVE with a UMRN, except account numbers ending 0000 (REJECTED -
 * e.g. account does not support e-NACH). Real adapters: sponsor bank e-NACH API, UPI AutoPay PSP.
 */
@Component
@ConditionalOnProperty(prefix = "secureedge.integration.mandate", name = "mode", havingValue = "mock", matchIfMissing = true)
class MockMandateAdapter implements MandatePort {

    private final ApiCallLogger log;

    MockMandateAdapter(ApiCallLogger log) {
        this.log = log;
    }

    @Override
    public String cancel(String umrn, String referenceId) {
        log.log("MANDATE_MOCK", "cancel", referenceId, 1, "{\"umrn\":\"" + umrn + "\"}", "{\"status\":\"CANCELLED\"}",
                200, "CANCELLED", null, 15);
        return "CXL-" + umrn;
    }

    @Override
    public Registration register(String type, String accountNumber, String ifsc, String holderName, BigDecimal maxAmount,
            String referenceId) {
        String request = PayloadMasker.mask("{\"type\":\"" + type + "\",\"accountNumber\":\"" + accountNumber
                + "\",\"ifsc\":\"" + ifsc + "\",\"maxAmount\":" + maxAmount + "}");
        if (accountNumber.endsWith("0000")) {
            Long id = log.log("MANDATE_MOCK", "register", referenceId, 1, request, "{\"status\":\"REJECTED\"}", 200,
                    "REJECTED", "Account not enabled for mandates", 20);
            return new Registration("REJECTED", null, "Account not enabled for mandates", id);
        }
        String umrn = (type.equals("UPI_AUTOPAY") ? "UPI" : "NACH") + UUID.randomUUID().toString().replace("-", "")
                .substring(0, 16).toUpperCase();
        Long id = log.log("MANDATE_MOCK", "register", referenceId, 1, request, "{\"status\":\"ACTIVE\",\"umrn\":\""
                + umrn + "\"}", 200, "ACTIVE", null, 20);
        return new Registration("ACTIVE", umrn, null, id);
    }
}
