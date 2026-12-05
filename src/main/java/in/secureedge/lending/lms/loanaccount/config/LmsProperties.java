package in.secureedge.lending.lms.loanaccount.config;

import java.math.BigDecimal;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param emiDay         day of month instalments fall due (29-31 -> month end)
 * @param dpdTolerance   overdue below this amount does not count for DPD (Blueprint 10.4, e.g. 100)
 */
@ConfigurationProperties(prefix = "secureedge.lms")
public record LmsProperties(Integer emiDay, BigDecimal dpdTolerance) {

    public LmsProperties {
        emiDay = emiDay == null ? 5 : emiDay;
        dpdTolerance = dpdTolerance == null ? new BigDecimal("100") : dpdTolerance;
    }
}
