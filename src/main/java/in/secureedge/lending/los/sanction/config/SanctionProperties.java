package in.secureedge.lending.los.sanction.config;

import java.math.BigDecimal;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** @param validityDays sanction validity (Blueprint 4.3: "e.g. 30 days, configurable"); gstPercent on fees */
@ConfigurationProperties(prefix = "secureedge.sanction")
public record SanctionProperties(Integer validityDays, BigDecimal gstPercent) {

    public SanctionProperties {
        validityDays = validityDays == null ? 30 : validityDays;
        gstPercent = gstPercent == null ? new BigDecimal("18") : gstPercent;
    }
}
