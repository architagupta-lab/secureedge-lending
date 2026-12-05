package in.secureedge.lending.platform.common.finance;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;

/**
 * Annual Percentage Rate for the KFS (Blueprint 10.1, RBI KFS directions): the monthly IRR of the
 * customer's cash flows - amount actually received (loan minus upfront fees and taxes) against every
 * instalment - expressed as an annual nominal rate (monthly IRR x 12), in percent, 2 decimals.
 * Solved by bisection to 1e-12; golden-tested against an independent computation.
 * Confirm the APR convention with the bank's compliance team before go-live.
 */
public final class AprCalculator {

    private static final MathContext MC = new MathContext(30, RoundingMode.HALF_UP);

    private AprCalculator() {
    }

    public static BigDecimal apr(BigDecimal netDisbursed, ScheduleCalculator.Schedule schedule) {
        BigDecimal lo = BigDecimal.ZERO;
        BigDecimal hi = BigDecimal.ONE;
        BigDecimal eps = new BigDecimal("1e-12");
        while (hi.subtract(lo).compareTo(eps) > 0) {
            BigDecimal mid = lo.add(hi).divide(BigDecimal.TWO, MC);
            if (npv(mid, netDisbursed, schedule).signum() > 0) {
                lo = mid;
            } else {
                hi = mid;
            }
        }
        return lo.multiply(BigDecimal.valueOf(1200)).setScale(2, RoundingMode.HALF_UP);
    }

    private static BigDecimal npv(BigDecimal monthlyRate, BigDecimal net, ScheduleCalculator.Schedule s) {
        BigDecimal sum = net.negate();
        BigDecimal factor = BigDecimal.ONE;
        BigDecimal step = BigDecimal.ONE.add(monthlyRate);
        for (ScheduleCalculator.Instalment i : s.instalments()) {
            factor = factor.multiply(step, MC);
            sum = sum.add(i.emi().amount().divide(factor, MC));
        }
        return sum;
    }
}
