package in.secureedge.lending.platform.batch.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import org.junit.jupiter.api.Test;

class MonthEndServiceTest {

    @Test
    void lastDayOfTheMonthIsItsOwnMonthEnd() {
        assertThat(MonthEndService.decide(LocalDate.of(2027, 1, 31), () -> {
            throw new AssertionError("history is not needed on a month-end");
        })).isEqualTo(LocalDate.of(2027, 1, 31));
        assertThat(MonthEndService.decide(LocalDate.of(2028, 2, 29), () -> 0)).isEqualTo(LocalDate.of(2028, 2, 29));
    }

    @Test
    void firstEodAfterAMissedMonthEndCatchesUp() {
        // 31 Jan 2027 is a Sunday: no EOD that day, so the job has not run for it
        assertThat(MonthEndService.decide(LocalDate.of(2027, 2, 1), () -> 0)).isEqualTo(LocalDate.of(2027, 1, 31));
        assertThat(MonthEndService.decide(LocalDate.of(2027, 1, 1), () -> 0)).isEqualTo(LocalDate.of(2026, 12, 31));
    }

    @Test
    void ordinaryDaysAndAlreadyDoneMonthEndsHaveNothingToDo() {
        assertThat(MonthEndService.decide(LocalDate.of(2027, 2, 10), () -> 1)).isNull();
        assertThat(MonthEndService.decide(LocalDate.of(2027, 2, 2), () -> 1)).as("month-end ran on 1 Feb or earlier").isNull();
    }
}
