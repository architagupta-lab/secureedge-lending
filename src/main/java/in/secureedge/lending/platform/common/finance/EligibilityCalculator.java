package in.secureedge.lending.platform.common.finance;

import in.secureedge.lending.platform.common.money.Money;
import in.secureedge.lending.platform.common.money.Rate;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Loan eligibility (Blueprint 10.6). Pure Java, golden-tested (EligibilityCalculatorTest).
 *
 * <ul>
 *   <li>FOIR = (existing EMIs + proposed EMI) / net monthly income</li>
 *   <li>Max allowed EMI = income x max FOIR - existing EMIs (not below zero)</li>
 *   <li>Income-based eligible amount = reverse EMI of the max allowed EMI, floored to the rupee</li>
 *   <li>Eligible = min(income-based, product max, requested[, collateral value x max LTV if secured])</li>
 * </ul>
 * Changes need Tech Lead + business sign-off (Blueprint 10).
 */
public final class EligibilityCalculator {

    private EligibilityCalculator() {
    }

    /**
     * @param collateralValue null when unsecured / not captured
     * @param maxLtv          e.g. 0.80; null when unsecured
     */
    public record Input(Money netMonthlyIncome, Money existingEmis, BigDecimal maxFoir, Rate rate, int tenureMonths,
            Money requestedAmount, Money productMaxAmount, boolean secured, Money collateralValue,
            BigDecimal maxLtv, EmiCalculator.EmiRounding rounding) {
    }

    /** {@code limitedBy}: INCOME, PRODUCT_MAX, REQUESTED or LTV - which constraint set the eligible amount. */
    public record Result(Money proposedEmi, BigDecimal foir, Money maxAllowedEmi, Money incomeBasedEligible,
            Money ltvCap, BigDecimal ltv, Money eligibleAmount, Money eligibleEmi, String limitedBy) {
    }

    public static Result calculate(Input in) {
        if (!in.netMonthlyIncome().isPositive()) {
            throw new IllegalArgumentException("Net monthly income must be positive");
        }
        BigDecimal income = in.netMonthlyIncome().amount();
        Money proposedEmi = EmiCalculator.emi(in.requestedAmount(), in.rate(), in.tenureMonths(),
                EmiCalculator.EmiRounding.NONE);
        BigDecimal foir = in.existingEmis().plus(proposedEmi).amount().divide(income, 4, RoundingMode.HALF_UP);

        Money maxAllowedEmi = Money.of(income.multiply(in.maxFoir())).minus(in.existingEmis());
        if (maxAllowedEmi.isNegative()) {
            maxAllowedEmi = Money.ZERO;
        }
        Money incomeBased = floorRupee(EmiCalculator.principalForEmi(maxAllowedEmi, in.rate(), in.tenureMonths()));

        record Limit(String name, Money amount) {
        }
        List<Limit> limits = new ArrayList<>(List.of(new Limit("INCOME", incomeBased),
                new Limit("PRODUCT_MAX", in.productMaxAmount()), new Limit("REQUESTED", in.requestedAmount())));
        Money ltvCap = null;
        BigDecimal ltv = null;
        if (in.secured() && in.collateralValue() != null && in.collateralValue().isPositive() && in.maxLtv() != null) {
            ltvCap = floorRupee(Money.of(in.collateralValue().amount().multiply(in.maxLtv())));
            ltv = in.requestedAmount().amount().divide(in.collateralValue().amount(), 4, RoundingMode.HALF_UP);
            limits.add(new Limit("LTV", ltvCap));
        }
        Limit binding = limits.stream().min(Comparator.comparing(Limit::amount)).orElseThrow();
        Money eligible = binding.amount();
        Money eligibleEmi = eligible.isPositive()
                ? EmiCalculator.emi(eligible, in.rate(), in.tenureMonths(), in.rounding()) : Money.ZERO;
        return new Result(proposedEmi, foir, maxAllowedEmi, incomeBased, ltvCap, ltv, eligible, eligibleEmi,
                binding.name());
    }

    private static Money floorRupee(Money m) {
        return Money.of(m.amount().setScale(0, RoundingMode.FLOOR));
    }
}
