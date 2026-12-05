package in.secureedge.lending.platform.common.config;

import static org.assertj.core.api.Assertions.assertThat;

import in.secureedge.lending.platform.common.finance.EligibilityCalculator;
import in.secureedge.lending.platform.common.finance.EmiCalculator;
import in.secureedge.lending.platform.common.money.Money;
import in.secureedge.lending.platform.common.money.Rate;
import java.math.BigDecimal;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvFileSource;

/** Golden data: values computed independently (40-digit decimals); must match to the paisa. */
class EligibilityCalculatorTest {

    @ParameterizedTest(name = "reverse EMI {0} @ {1}% x {2} = {3}")
    @CsvFileSource(resources = "/golden/emi_reverse.csv")
    void reverseEmi(String emi, String rate, int months, String expected) {
        assertThat(EmiCalculator.principalForEmi(Money.of(emi), Rate.of(rate), months)).isEqualTo(Money.of(expected));
    }

    @ParameterizedTest(name = "{0}")
    @CsvFileSource(resources = "/golden/eligibility.csv")
    void eligibility(String name, String income, String existing, String maxFoir, String rate, int months,
            String requested, String productMax, boolean secured, String collateral, String maxLtv,
            String expProposedEmi, String expFoir, String expMaxEmi, String expIncomeBased, String expEligible,
            String expLimitedBy, String expLtv) {
        var r = EligibilityCalculator.calculate(new EligibilityCalculator.Input(Money.of(income), Money.of(existing),
                new BigDecimal(maxFoir), Rate.of(rate), months, Money.of(requested), Money.of(productMax), secured,
                collateral == null ? null : Money.of(collateral), maxLtv == null ? null : new BigDecimal(maxLtv),
                EmiCalculator.EmiRounding.NONE));
        assertThat(r.proposedEmi()).isEqualTo(Money.of(expProposedEmi));
        assertThat(r.foir()).isEqualByComparingTo(expFoir);
        assertThat(r.maxAllowedEmi()).isEqualTo(Money.of(expMaxEmi));
        assertThat(r.incomeBasedEligible()).isEqualTo(Money.of(expIncomeBased));
        assertThat(r.eligibleAmount()).isEqualTo(Money.of(expEligible));
        assertThat(r.limitedBy()).isEqualTo(expLimitedBy);
        if (expLtv != null) {
            assertThat(r.ltv()).isEqualByComparingTo(expLtv);
        }
    }
}
