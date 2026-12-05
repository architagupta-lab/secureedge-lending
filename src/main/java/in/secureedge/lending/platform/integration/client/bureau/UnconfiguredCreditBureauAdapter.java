package in.secureedge.lending.platform.integration.client.bureau;

import in.secureedge.lending.platform.integration.api.CreditBureauPort;
import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Production default until the bank chooses its bureau (Blueprint 15.3 open decision): every pull
 * returns ERROR "not configured" - nothing fake ever reaches a real credit decision. Replace with the
 * CIBIL / Experian / Equifax / CRIF adapter (mode=cibil etc.) when the contract is signed.
 */
@Component
@ConditionalOnProperty(prefix = "secureedge.integration.bureau", name = "mode", havingValue = "none")
class UnconfiguredCreditBureauAdapter implements CreditBureauPort {

    @Override
    public BureauReport pullConsumerReport(BureauRequest request) {
        return new BureauReport("NONE", "ERROR", null, List.of(), 0, null, null, null,
                "Credit bureau integration is not configured for this environment");
    }
}
