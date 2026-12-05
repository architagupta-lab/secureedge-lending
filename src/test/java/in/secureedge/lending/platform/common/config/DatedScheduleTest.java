package in.secureedge.lending.platform.common.config;

import static org.assertj.core.api.Assertions.assertThat;

import in.secureedge.lending.platform.common.finance.DatedScheduleCalculator;
import in.secureedge.lending.platform.common.money.Money;
import in.secureedge.lending.platform.common.money.Rate;
import java.time.LocalDate;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvFileSource;

/** Golden: due dates, broken-period interest, first and last instalment (independent computation). */
class DatedScheduleTest {

    @ParameterizedTest(name = "disbursed {4} -> first due {6}, BPI {8}")
    @CsvFileSource(resources = "/golden/dated_schedule.csv")
    void datedSchedule(String p, String rate, int n, String emi, LocalDate disb, int day, LocalDate first, long bpiDays,
            String bpi, String int1, String prin1, String emi1, LocalDate maturity, String lastEmi) {
        var s = DatedScheduleCalculator.build(Money.of(p), Rate.of(rate), n, Money.of(emi), disb, day);
        assertThat(s.firstDueDate()).isEqualTo(first);
        assertThat(s.bpiDays()).isEqualTo(bpiDays);
        assertThat(s.bpi()).isEqualTo(Money.of(bpi));
        assertThat(s.rows().get(0).interest()).isEqualTo(Money.of(int1));
        assertThat(s.rows().get(0).principal()).isEqualTo(Money.of(prin1));
        assertThat(s.rows().get(0).emi()).isEqualTo(Money.of(emi1));
        assertThat(s.maturityDate()).isEqualTo(maturity);
        assertThat(s.rows().get(n - 1).emi()).isEqualTo(Money.of(lastEmi));
        assertThat(s.rows().get(n - 1).closing()).isEqualTo(Money.ZERO);
    }
}
