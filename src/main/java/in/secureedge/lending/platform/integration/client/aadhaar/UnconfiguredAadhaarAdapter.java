package in.secureedge.lending.platform.integration.client.aadhaar;

import in.secureedge.lending.platform.integration.api.AadhaarPort;
import in.secureedge.lending.platform.integration.api.VerificationStatus;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Production default until the bank has its KUA/ASA licence (Blueprint 15.3 open decision): every call is ERROR
 * "not configured", so KYC falls back to the manual check and nothing fake is ever accepted.
 */
@Component
@ConditionalOnProperty(prefix = "secureedge.integration.aadhaar", name = "mode", havingValue = "none")
class UnconfiguredAadhaarAdapter implements AadhaarPort {

    @Override
    public OtpRequest requestOtp(String aadhaarNumber, String nameHint, String referenceId) {
        return new OtpRequest(VerificationStatus.ERROR, null, null, "Aadhaar OTP eKYC is not configured for this environment");
    }

    @Override
    public AadhaarResult verifyOtp(String otpTxnRef, String otp, String referenceId) {
        return new AadhaarResult(VerificationStatus.ERROR, null, null, null, null, "Aadhaar OTP eKYC is not configured for this environment");
    }
}
