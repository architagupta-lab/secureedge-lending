package in.secureedge.lending.platform.common.money;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;

/** Annual interest rate in percent (e.g. 12.5 = 12.5% p.a.), scale 6 (Blueprint 7.4 rule 1). */
public record Rate(BigDecimal annualPercent) {

    public static final int SCALE = 6;

    public Rate {
        Objects.requireNonNull(annualPercent, "annualPercent");
        if (annualPercent.signum() < 0) {
            throw new IllegalArgumentException("Rate cannot be negative");
        }
        annualPercent = annualPercent.setScale(SCALE, RoundingMode.HALF_UP);
    }

    public static Rate of(String percent) {
        return new Rate(new BigDecimal(percent));
    }
}
