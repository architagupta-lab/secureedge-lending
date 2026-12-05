package in.secureedge.lending.platform.common.config;

import static org.assertj.core.api.Assertions.assertThat;

import in.secureedge.lending.platform.common.finance.FeeCalculator;
import in.secureedge.lending.platform.common.money.Money;
import java.math.BigDecimal;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class FeeCalculatorTest {

    @ParameterizedTest(name = "{0} {1} on {2} [{3},{4}] -> {6} + GST {7}")
    @CsvSource(nullValues = "NULL", value = {
            // type, value, base, min, max, gst?, expAmount, expGst      (GST 18%)
            "PERCENT, 1.5, 300000, 1000, 10000, true, 4500, 810.00",     // 1.5% of 3L = 4500
            "PERCENT, 1.5, 50000, 1000, 10000, true, 1000, 180.00",      // 750 -> min 1000
            "PERCENT, 1.5, 2500000, 1000, 10000, true, 10000, 1800.00",  // 37500 -> max 10000
            "PERCENT, 0.25, 150000, 250, NULL, true, 375, 67.50",
            "PERCENT, 0.5, 333333, NULL, NULL, false, 1667, 0.00",       // 1666.665 -> 1666.67 -> 1667
            "FLAT, 500, 100000, NULL, NULL, true, 500, 90.00"})
    void computesFee(String type, String value, String base, String min, String max, boolean gst, String expAmount,
            String expGst) {
        var f = FeeCalculator.charge(type, new BigDecimal(value), Money.of(base), min == null ? null : new BigDecimal(min),
                max == null ? null : new BigDecimal(max), gst, new BigDecimal("18"));
        assertThat(f.amount()).isEqualTo(Money.of(expAmount));
        assertThat(f.gst()).isEqualTo(Money.of(expGst));
        assertThat(f.total()).isEqualTo(Money.of(expAmount).plus(Money.of(expGst)));
    }
}
