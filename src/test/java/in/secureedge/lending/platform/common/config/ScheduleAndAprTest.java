package in.secureedge.lending.platform.common.config;

import static org.assertj.core.api.Assertions.assertThat;

import in.secureedge.lending.platform.common.finance.AprCalculator;
import in.secureedge.lending.platform.common.finance.ScheduleCalculator;
import in.secureedge.lending.platform.common.money.Money;
import in.secureedge.lending.platform.common.money.Rate;
import java.math.BigDecimal;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvFileSource;

/** Golden data for the repayment schedule and APR (Blueprint 10.1-10.2, 14.1). Must match to the paisa. */
class ScheduleAndAprTest {

    @ParameterizedTest(name = "{0} @ {1}% x {2}")
    @CsvFileSource(resources = "/golden/schedule_apr.csv")
    void scheduleAndApr(String p, String rate, int n, String emi, String fee, String gst, String totalInterest,
            String lastEmi, String lastPrincipal, String firstInterest, String firstPrincipal, String apr) {
        var s = ScheduleCalculator.build(Money.of(p), Rate.of(rate), n, Money.of(emi));
        assertThat(s.instalments()).hasSize(n);
        assertThat(s.totalInterest()).isEqualTo(Money.of(totalInterest));
        assertThat(s.last().emi()).isEqualTo(Money.of(lastEmi));
        assertThat(s.last().principal()).isEqualTo(Money.of(lastPrincipal));
        assertThat(s.last().closing()).isEqualTo(Money.ZERO);
        assertThat(s.instalments().get(0).interest()).isEqualTo(Money.of(firstInterest));
        assertThat(s.instalments().get(0).principal()).isEqualTo(Money.of(firstPrincipal));
        assertThat(s.totalPayable()).isEqualTo(Money.of(p).plus(Money.of(totalInterest)));
        BigDecimal net = new BigDecimal(p).subtract(new BigDecimal(fee)).subtract(new BigDecimal(gst));
        assertThat(AprCalculator.apr(net, s)).isEqualByComparingTo(apr);
    }
}
