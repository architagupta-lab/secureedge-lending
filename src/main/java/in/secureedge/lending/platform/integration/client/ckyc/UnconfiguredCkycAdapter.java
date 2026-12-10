package in.secureedge.lending.platform.integration.client.ckyc;

import in.secureedge.lending.platform.integration.api.CkycPort;
import in.secureedge.lending.platform.integration.api.VerificationStatus;
import java.time.LocalDate;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Production default until the bank has CERSAI access: every call is ERROR "not configured", so the CKYC check goes
 * to officer review (manual KYC documents) and nothing fake is ever accepted.
 */
@Component
@ConditionalOnProperty(prefix = "secureedge.integration.ckyc", name = "mode", havingValue = "none")
class UnconfiguredCkycAdapter implements CkycPort {

    private static final String MESSAGE = "CKYC is not configured for this environment";

    @Override
    public SearchResult search(String pan, LocalDate dob, String nameHint, String referenceId) {
        return new SearchResult(VerificationStatus.ERROR, null, null, null, null, null, MESSAGE);
    }

    @Override
    public OtpRequest requestDownloadOtp(String searchRef, String referenceId) {
        return new OtpRequest(VerificationStatus.ERROR, null, null, MESSAGE);
    }

    @Override
    public DownloadResult download(String otpTxnRef, String otp, String referenceId) {
        return new DownloadResult(VerificationStatus.ERROR, null, null, MESSAGE);
    }
}
