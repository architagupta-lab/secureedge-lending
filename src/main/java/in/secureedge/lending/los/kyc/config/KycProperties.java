package in.secureedge.lending.los.kyc.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Name-match bands (0-100). Defaults: >= 90 pass, 70-89 officer review, < 70 mismatch. */
@ConfigurationProperties(prefix = "secureedge.kyc.name-match")
public record KycProperties(Integer autoPass, Integer review) {

    public KycProperties {
        autoPass = autoPass == null ? 90 : autoPass;
        review = review == null ? 70 : review;
        if (review > autoPass) {
            throw new IllegalStateException("secureedge.kyc.name-match.review must be <= auto-pass");
        }
    }
}
