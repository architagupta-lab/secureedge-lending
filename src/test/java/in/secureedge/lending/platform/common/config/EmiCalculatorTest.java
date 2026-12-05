package in.secureedge.lending.platform.common.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import in.secureedge.lending.platform.common.finance.EmiCalculator;
import in.secureedge.lending.platform.common.finance.EmiCalculator.EmiRounding;
import in.secureedge.lending.platform.common.money.Money;
import in.secureedge.lending.platform.common.money.Rate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvFileSource;

/** Golden-data test: every row in golden/emi_reducing.csv must match to the paisa. */
class EmiCalculatorTest {

    @ParameterizedTest(name = "{0} @ {1}% x {2}m ({3}) = {4}")
    @CsvFileSource(resources = "/golden/emi_reducing.csv", delimiter = ',', lineSeparator = "\n")
    void matchesGoldenData(String principal, String rate, int months, String rounding, String expected) {
        Money emi = EmiCalculator.emi(Money.of(principal), Rate.of(rate), months, EmiRounding.valueOf(rounding));
        assertThat(emi).isEqualTo(Money.of(expected));
    }

    @Test
    void totalInterestIsEmiTimesTenureMinusPrincipal() {
        Money p = Money.of("300000");
        Money emi = EmiCalculator.emi(p, Rate.of("11.5"), 36, EmiRounding.NONE);
        assertThat(EmiCalculator.totalInterest(p, emi, 36)).isEqualTo(Money.of("56140.80"));
    }

    @Test
    void rejectsInvalidInput() {
        assertThatThrownBy(() -> EmiCalculator.emi(Money.ZERO, Rate.of("10"), 12, EmiRounding.NONE))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> EmiCalculator.emi(Money.of("1000"), Rate.of("10"), 0, EmiRounding.NONE))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
