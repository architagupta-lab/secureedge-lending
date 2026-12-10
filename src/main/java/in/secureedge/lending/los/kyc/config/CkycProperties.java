package in.secureedge.lending.los.kyc.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** CKYC (task 40): search every applicant on submission; download OTP lifetime and wrong-OTP limit. */
@ConfigurationProperties(prefix = "secureedge.kyc.ckyc")
public record CkycProperties(Boolean autoSearch, Duration otpTtl, Integer maxAttempts) {

    public CkycProperties {
        autoSearch = autoSearch == null ? Boolean.TRUE : autoSearch;
        otpTtl = otpTtl == null ? Duration.ofMinutes(10) : otpTtl;
        maxAttempts = maxAttempts == null ? 3 : maxAttempts;
    }
}
