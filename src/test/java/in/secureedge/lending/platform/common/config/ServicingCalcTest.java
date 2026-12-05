package in.secureedge.lending.platform.common.config;

import static org.assertj.core.api.Assertions.assertThat;

import in.secureedge.lending.platform.common.finance.DatedScheduleCalculator;
import in.secureedge.lending.platform.common.finance.EmiCalculator;
import in.secureedge.lending.platform.common.finance.ForeclosureCalculator;
import in.secureedge.lending.platform.common.money.Money;
import in.secureedge.lending.platform.common.money.Rate;
import java.math.BigDecimal;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Prepayment / foreclosure maths (Blueprint 10.10) - values from an independent 50-digit computation. */
class ServicingCalcTest {

    @ParameterizedTest(name = "{0} @ {1}% with EMI {2} -> {3} instalments")
    @CsvSource({"242982, 11.5, 9893, 29", "2500000, 8.75, 22093, 240", "100000, 12, 8885, 12"})
    void tenureFor(String p, String rate, String emi, int n) {
        assertThat(EmiCalculator.tenureFor(Money.of(p), Rate.of(rate), Money.of(emi))).isEqualTo(n);
    }

    @Test
    void reduceEmiAfterPrepayment() {
        assertThat(EmiCalculator.emi(Money.of("242982"), Rate.of("11.5"), 35, EmiCalculator.EmiRounding.NEAREST_RUPEE))
                .isEqualTo(Money.of("8205"));
    }

    @Test
    void continuationScheduleNumbersAndDates() {
        var s = DatedScheduleCalculator.continuing(Money.of("242982"), Rate.of("11.5"), 35, Money.of("8205"),
                LocalDate.of(2027, 2, 5), 5, 2);
        assertThat(s.rows().get(0).number()).isEqualTo(2);
        assertThat(s.rows().get(0).dueDate()).isEqualTo(LocalDate.of(2027, 2, 5));
        assertThat(s.rows().get(0).interest()).isEqualTo(Money.of("2328.58")); // 242982 x 11.5 / 1200
        assertThat(s.rows().get(34).number()).isEqualTo(36);
        assertThat(s.rows().get(34).closing()).isEqualTo(Money.ZERO);
        assertThat(s.bpi()).isEqualTo(Money.ZERO);
    }

    @Test
    void fixedRateForeclosureWithChargeAndGst() {
        var q = ForeclosureCalculator.quote(new ForeclosureCalculator.Input(new BigDecimal("285896.74"), BigDecimal.ZERO,
                BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("11.5"), LocalDate.of(2027, 3, 5), LocalDate.of(2027, 3, 25),
                false, true, new BigDecimal("4"), new BigDecimal("18")));
        assertThat(q.interestDays()).isEqualTo(20);
        assertThat(q.brokenInterest()).isEqualByComparingTo("1801.54");
        assertThat(q.foreclosureCharge()).isEqualByComparingTo("11436");
        assertThat(q.foreclosureGst()).isEqualByComparingTo("2058.48");
        assertThat(q.total()).isEqualByComparingTo("301192.76");
        assertThat(q.chargeWaivedByRegulation()).isFalse();
    }

    @Test
    void floatingRateIndividualPaysNoForeclosureCharge() {
        var q = ForeclosureCalculator.quote(new ForeclosureCalculator.Input(new BigDecimal("2400000"), BigDecimal.ZERO,
                new BigDecimal("1500"), new BigDecimal("200"), new BigDecimal("8.75"), LocalDate.of(2027, 3, 5),
                LocalDate.of(2027, 3, 22), true, true, new BigDecimal("4"), new BigDecimal("18")));
        assertThat(q.chargeWaivedByRegulation()).isTrue();
        assertThat(q.foreclosureCharge()).isEqualByComparingTo("0");
        assertThat(q.brokenInterest()).isEqualByComparingTo("9780.82");
        assertThat(q.total()).isEqualByComparingTo("2411080.82"); // 2400000 + 9780.82 + 1500 - 200
    }
}
