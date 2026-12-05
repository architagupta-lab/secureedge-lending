package in.secureedge.lending.platform.common.finance;

import in.secureedge.lending.platform.common.money.Money;
import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Charge amount from product configuration (cfg_product_charge): FLAT value, or PERCENT of the base
 * clamped to [min, max]; GST added when applicable. Rounded to the rupee (HALF_UP), GST to the paisa.
 */
public final class FeeCalculator {

    private FeeCalculator() {
    }

    public record Fee(Money amount, Money gst, Money total) {
    }

    /** @param value percent (e.g. 1.5 = 1.5%) for PERCENT, rupees for FLAT; min/max nullable */
    public static Fee charge(String calcType, BigDecimal value, Money base, BigDecimal min, BigDecimal max,
            boolean gstApplicable, BigDecimal gstPercent) {
        BigDecimal amount = "FLAT".equals(calcType) ? value
                : base.amount().multiply(value).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
        if (min != null && amount.compareTo(min) < 0) {
            amount = min;
        }
        if (max != null && amount.compareTo(max) > 0) {
            amount = max;
        }
        amount = amount.setScale(0, RoundingMode.HALF_UP);
        BigDecimal gst = gstApplicable
                ? amount.multiply(gstPercent).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP) : BigDecimal.ZERO;
        return new Fee(Money.of(amount), Money.of(gst), Money.of(amount.add(gst)));
    }
}
