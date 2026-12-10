package in.secureedge.lending.platform.integration.client.frms;

import in.secureedge.lending.platform.integration.api.FrmsPort;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Production default until FRMS is connected: every call is ERROR "not configured", so the screening follows the
 * fail-open / fail-closed setting (secureedge.kyc.frms.failure-mode) and nothing fake is ever reported as clear.
 */
@Component
@ConditionalOnProperty(prefix = "secureedge.integration.frms", name = "mode", havingValue = "none")
class UnconfiguredFrmsAdapter implements FrmsPort {

    @Override
    public FrmsResult screen(FrmsRequest request) {
        return new FrmsResult(Decision.ERROR, null, null, null, "FRMS is not configured for this environment");
    }
}
