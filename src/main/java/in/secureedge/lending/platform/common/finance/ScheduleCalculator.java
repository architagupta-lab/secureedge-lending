package in.secureedge.lending.platform.common.finance;

import in.secureedge.lending.platform.common.money.Money;
import in.secureedge.lending.platform.common.money.Rate;
import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

/**
 * Reducing-balance repayment schedule (Blueprint 10.2, monthly-rate method): interest = opening x r
 * (to the paisa), principal = EMI - interest, closing = opening - principal. The last instalment
 * clears the balance exactly, absorbing EMI rounding (Blueprint 10.1). Pure Java, golden-tested.
 * Day-count (ACTUAL_365 / 30_360) and broken-period variants come with the LMS schedule module.
 */
public final class ScheduleCalculator {

    private static final MathContext MC = new MathContext(20, RoundingMode.HALF_UP);

    private ScheduleCalculator() {
    }

    public record Instalment(int number, Money opening, Money interest, Money principal, Money emi, Money closing) {
    }

    public record Schedule(List<Instalment> instalments, Money totalInterest, Money totalPayable) {
        public Instalment last() {
            return instalments.get(instalments.size() - 1);
        }
    }

    public static Schedule build(Money principal, Rate rate, int months, Money emi) {
        BigDecimal r = rate.annualPercent().divide(BigDecimal.valueOf(1200), MC);
        BigDecimal balance = principal.amount();
        List<Instalment> rows = new ArrayList<>(months);
        BigDecimal totalInterest = BigDecimal.ZERO;
        BigDecimal totalPaid = BigDecimal.ZERO;
        for (int i = 1; i <= months; i++) {
            BigDecimal interest = balance.multiply(r, MC).setScale(2, RoundingMode.HALF_UP);
            BigDecimal principalPart;
            BigDecimal instalment;
            if (i == months) {
                principalPart = balance;
                instalment = balance.add(interest);
            } else {
                principalPart = emi.amount().subtract(interest);
                instalment = emi.amount();
            }
            BigDecimal closing = balance.subtract(principalPart);
            rows.add(new Instalment(i, Money.of(balance), Money.of(interest), Money.of(principalPart),
                    Money.of(instalment), Money.of(closing)));
            totalInterest = totalInterest.add(interest);
            totalPaid = totalPaid.add(instalment);
            balance = closing;
        }
        return new Schedule(rows, Money.of(totalInterest), Money.of(totalPaid));
    }
}
