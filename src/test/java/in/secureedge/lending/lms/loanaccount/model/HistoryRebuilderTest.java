package in.secureedge.lending.lms.loanaccount.model;

import static org.assertj.core.api.Assertions.assertThat;

import in.secureedge.lending.lms.loanaccount.model.HistoryRebuilder.AccrualRow;
import in.secureedge.lending.lms.loanaccount.model.HistoryRebuilder.Inst;
import in.secureedge.lending.lms.loanaccount.model.HistoryRebuilder.Movement;
import in.secureedge.lending.lms.loanaccount.model.HistoryRebuilder.Paid;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Golden cases for the as-of arithmetic behind the backdated recompute (task 35). */
class HistoryRebuilderTest {

    private static final BigDecimal TOL = new BigDecimal("100");
    private static final List<Inst> INSTS = List.of(
            new Inst(1, LocalDate.of(2026, 1, 5), bd("10000")),
            new Inst(2, LocalDate.of(2026, 2, 5), bd("10000")));

    private static BigDecimal bd(String s) {
        return new BigDecimal(s);
    }

    private static LocalDate d(int m, int day) {
        return LocalDate.of(2026, m, day);
    }

    @Test
    void unpaidInstalmentAgesDayByDay() {
        assertThat(HistoryRebuilder.dpdOn(d(1, 4), INSTS, List.of(), TOL).dpd()).isZero();
        assertThat(HistoryRebuilder.dpdOn(d(1, 5), INSTS, List.of(), TOL).dpd()).isZero();
        assertThat(HistoryRebuilder.dpdOn(d(1, 15), INSTS, List.of(), TOL).dpd()).isEqualTo(10);
        var feb = HistoryRebuilder.dpdOn(d(2, 10), INSTS, List.of(), TOL);
        assertThat(feb.dpd()).isEqualTo(36); // oldest unpaid is instalment 1
        assertThat(feb.overdue()).isEqualByComparingTo("20000");
    }

    @Test
    void backdatedReceiptClearsDpdFromItsValueDateOnly() {
        List<Paid> paid = List.of(new Paid(1, d(1, 10), bd("10000")));
        assertThat(HistoryRebuilder.dpdOn(d(1, 9), INSTS, paid, TOL).dpd()).isEqualTo(4);   // before the value date: still overdue
        assertThat(HistoryRebuilder.dpdOn(d(1, 10), INSTS, paid, TOL).dpd()).isZero();      // from the value date: cleared
        assertThat(HistoryRebuilder.dpdOn(d(2, 10), INSTS, paid, TOL).dpd()).isEqualTo(5);  // instalment 2 now the oldest
    }

    @Test
    void reversalNetsTheReceiptOutAsIfItNeverHappened() {
        List<Paid> paid = List.of(new Paid(1, d(1, 10), bd("10000")), new Paid(1, d(1, 10), bd("-10000")));
        assertThat(HistoryRebuilder.dpdOn(d(1, 20), INSTS, paid, TOL).dpd()).isEqualTo(15);
        assertThat(HistoryRebuilder.clearedOn(INSTS, paid)).doesNotContainKey(1);
    }

    @Test
    void shortfallWithinToleranceDoesNotCount() {
        List<Paid> paid = List.of(new Paid(1, d(1, 6), bd("9950")));
        assertThat(HistoryRebuilder.dpdOn(d(1, 20), INSTS, paid, TOL).dpd()).isZero();
        assertThat(HistoryRebuilder.dpdOn(d(1, 20), INSTS, paid, TOL).overdue()).isEqualByComparingTo("50");
    }

    @Test
    void clearedOnIsTheDateTheCumulativePaymentReachesTheDemand() {
        List<Paid> paid = List.of(new Paid(1, d(1, 8), bd("4000")), new Paid(1, d(1, 12), bd("6000")),
                new Paid(2, d(2, 1), bd("10000")));
        var cleared = HistoryRebuilder.clearedOn(INSTS, paid);
        assertThat(cleared.get(1)).isEqualTo(d(1, 12));
        assertThat(cleared.get(2)).isEqualTo(d(2, 1)); // paid in advance: before its due date
    }

    @Test
    void accrualFollowsPrincipalAsOfEachDateAndRebuildsCumulative() {
        // 1,00,000 disbursed 1 Jan at 36.5% -> 100.00 a day; 40,000 principal repaid with value date 3 Jan
        List<Movement> moves = List.of(new Movement(d(1, 1), bd("100000")), new Movement(d(1, 3), bd("-40000")));
        BigDecimal rate = bd("36.5");
        List<AccrualRow> stored = List.of(
                new AccrualRow(1, d(1, 1), rate, bd("100000"), bd("100.00"), bd("100.00")),
                new AccrualRow(2, d(1, 2), rate, bd("100000"), bd("100.00"), bd("200.00")),
                new AccrualRow(3, d(1, 3), rate, bd("100000"), bd("100.00"), bd("300.00")),
                new AccrualRow(4, d(1, 4), rate, bd("100000"), bd("100.00"), bd("400.00")));
        var out = HistoryRebuilder.reaccrue(stored, moves, List.of(d(1, 5)), d(1, 3));
        assertThat(out.get(1).amount()).isEqualByComparingTo("100.00");     // before the value date: kept
        assertThat(out.get(2).openingPrincipal()).isEqualByComparingTo("60000");
        assertThat(out.get(2).amount()).isEqualByComparingTo("60.00");
        assertThat(out.get(2).cumulative()).isEqualByComparingTo("260.00");
        assertThat(out.get(3).cumulative()).isEqualByComparingTo("320.00");
    }

    @Test
    void recomputeWithNoChangeReproducesTheStoredRows() {
        List<Movement> moves = List.of(new Movement(d(1, 1), bd("100000")));
        BigDecimal rate = bd("36.5");
        List<AccrualRow> stored = List.of(
                new AccrualRow(1, d(1, 1), rate, bd("100000"), bd("100.00"), bd("100.00")),
                new AccrualRow(2, d(1, 2), rate, bd("100000"), bd("100.00"), bd("200.00")));
        assertThat(HistoryRebuilder.reaccrue(stored, moves, List.of(), d(1, 1))).isEqualTo(stored);
    }
}
