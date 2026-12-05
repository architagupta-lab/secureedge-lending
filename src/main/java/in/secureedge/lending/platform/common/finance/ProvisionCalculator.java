package in.secureedge.lending.platform.common.finance;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Provision (Blueprint 5.1.5 table; cfg_provision_rate): exposure split into a secured portion (up to the
 * realisable security value) and an unsecured portion, each at its rate. Rounded to the paisa.
 */
public final class ProvisionCalculator {

    private ProvisionCalculator() {
    }

    public record Result(BigDecimal securedPortion, BigDecimal unsecuredPortion, BigDecimal provision) {
    }

    /** rates in percent, e.g. 15 and 25 for sub-standard. */
    public static Result provision(BigDecimal exposure, BigDecimal securityValue, BigDecimal securedRate,
            BigDecimal unsecuredRate) {
        BigDecimal e = exposure.max(BigDecimal.ZERO);
        BigDecimal secured = securityValue == null ? BigDecimal.ZERO : e.min(securityValue.max(BigDecimal.ZERO));
        BigDecimal unsecured = e.subtract(secured);
        BigDecimal p = secured.multiply(securedRate).add(unsecured.multiply(unsecuredRate))
                .divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
        return new Result(secured, unsecured, p);
    }
}
