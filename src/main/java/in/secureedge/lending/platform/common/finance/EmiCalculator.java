package in.secureedge.lending.platform.common.finance;

import in.secureedge.lending.platform.common.money.Money;
import in.secureedge.lending.platform.common.money.Rate;
import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;

/**
 * EMI on reducing balance (Blueprint 10.1):
 * EMI = P * r * (1+r)^n / ((1+r)^n - 1), r = annual% / (12*100).
 *
 * <p>Pure Java, no Spring: golden-data tested in EmiCalculatorTest. Changes need Tech Lead and
 * business sign-off.
 */
public final class EmiCalculator {

    private static final MathContext MC = new MathContext(20, RoundingMode.HALF_UP);
    private static final BigDecimal MONTHS_X_100 = new BigDecimal("1200");

    /** How the final EMI is rounded (product configuration). */
    public enum EmiRounding { NONE, NEAREST_RUPEE, UP_RUPEE }

    private EmiCalculator() {
    }

    public static Money emi(Money principal, Rate rate, int months, EmiRounding rounding) {
        if (months <= 0) {
            throw new IllegalArgumentException("Tenure must be positive");
        }
        if (!principal.isPositive()) {
            throw new IllegalArgumentException("Principal must be positive");
        }
        BigDecimal p = principal.amount();
        BigDecimal raw;
        if (rate.annualPercent().signum() == 0) {
            raw = p.divide(BigDecimal.valueOf(months), MC);
        } else {
            BigDecimal r = rate.annualPercent().divide(MONTHS_X_100, MC);
            BigDecimal pow = BigDecimal.ONE.add(r).pow(months, MC);
            raw = p.multiply(r, MC).multiply(pow, MC).divide(pow.subtract(BigDecimal.ONE), MC);
        }
        return Money.of(switch (rounding) {
            case NONE -> raw.setScale(Money.SCALE, RoundingMode.HALF_UP);
            case NEAREST_RUPEE -> raw.setScale(0, RoundingMode.HALF_UP);
            case UP_RUPEE -> raw.setScale(0, RoundingMode.CEILING);
        });
    }

    /**
     * Reverse EMI: the largest principal that the given EMI repays over {@code months} at {@code rate}
     * (Blueprint 10.6). P = EMI x ((1+r)^n - 1) / (r (1+r)^n). Result truncated to the paisa.
     */
    public static Money principalForEmi(Money emi, Rate rate, int months) {
        if (months <= 0) {
            throw new IllegalArgumentException("Tenure must be positive");
        }
        if (!emi.isPositive()) {
            return Money.ZERO;
        }
        BigDecimal e = emi.amount();
        if (rate.annualPercent().signum() == 0) {
            return Money.of(e.multiply(BigDecimal.valueOf(months)));
        }
        BigDecimal r = rate.annualPercent().divide(MONTHS_X_100, MC);
        BigDecimal pow = BigDecimal.ONE.add(r).pow(months, MC);
        return Money.of(e.multiply(pow.subtract(BigDecimal.ONE), MC).divide(r.multiply(pow, MC), MC)
                .setScale(Money.SCALE, RoundingMode.HALF_UP));
    }

    /**
     * Number of instalments of {@code emi} needed to repay {@code principal} (reduce-tenure prepayment):
     * n = ceil( ln(EMI / (EMI - P r)) / ln(1 + r) ). The last instalment absorbs the difference.
     */
    public static int tenureFor(Money principal, Rate rate, Money emi) {
        BigDecimal r = rate.annualPercent().divide(MONTHS_X_100, MC);
        BigDecimal interest = principal.amount().multiply(r, MC);
        if (emi.amount().compareTo(interest) <= 0) {
            throw new IllegalArgumentException("EMI does not cover the monthly interest");
        }
        if (r.signum() == 0) {
            return principal.amount().divide(emi.amount(), 0, RoundingMode.CEILING).intValue();
        }
        double n = Math.log(emi.amount().doubleValue() / emi.amount().subtract(interest).doubleValue())
                / Math.log(1 + r.doubleValue());
        return (int) Math.ceil(n - 1e-9);
    }

    /** Total interest payable over the tenure if every EMI is paid on time (indicative). */
    public static Money totalInterest(Money principal, Money emi, int months) {
        return emi.times(BigDecimal.valueOf(months)).minus(principal);
    }
}
