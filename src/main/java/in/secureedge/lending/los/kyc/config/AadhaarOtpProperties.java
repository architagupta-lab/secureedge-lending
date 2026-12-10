package in.secureedge.lending.los.kyc.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Aadhaar OTP limits: OTP lifetime, wrong-OTP attempts per transaction, OTP requests per applicant per day. */
@ConfigurationProperties(prefix = "secureedge.kyc.aadhaar-otp")
public record AadhaarOtpProperties(Duration ttl, Integer maxAttempts, Integer maxRequestsPerDay) {

    public AadhaarOtpProperties {
        ttl = ttl == null ? Duration.ofMinutes(10) : ttl;
        maxAttempts = maxAttempts == null ? 3 : maxAttempts;
        maxRequestsPerDay = maxRequestsPerDay == null ? 5 : maxRequestsPerDay;
    }
}
