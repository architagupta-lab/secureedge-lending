package in.secureedge.lending.los.credit.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** @param bureauValidityDays a report pulled within this many days is reused (Blueprint 4.4: every pull costs money). */
@ConfigurationProperties(prefix = "secureedge.credit")
public record CreditProperties(Integer bureauValidityDays) {

    public CreditProperties {
        bureauValidityDays = bureauValidityDays == null ? 30 : bureauValidityDays;
    }
}
