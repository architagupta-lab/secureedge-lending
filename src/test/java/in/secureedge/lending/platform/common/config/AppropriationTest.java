package in.secureedge.lending.platform.common.config;

import static org.assertj.core.api.Assertions.assertThat;

import in.secureedge.lending.platform.common.finance.Appropriation;
import in.secureedge.lending.platform.common.finance.Appropriation.ChargeDue;
import in.secureedge.lending.platform.common.finance.Appropriation.Due;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** Hand-computed appropriation cases (Blueprint 5.3, 14.2 "receipt allocation: partial, excess, multiple overdue"). */
class AppropriationTest {

    static final LocalDate JAN5 = LocalDate.of(2027, 1, 5);
    static final LocalDate FEB5 = LocalDate.of(2027, 2, 5);
    static final LocalDate MAR5 = LocalDate.of(2027, 3, 5);
    // instalment 1: interest 3253.08, principal 7018.00 ; instalment 2: interest 2807.74, principal 7085.26
    static final Due I1 = new Due(1, JAN5, new BigDecimal("3253.08"), new BigDecimal("7018.00"));
    static final Due I2 = new Due(2, FEB5, new BigDecimal("2807.74"), new BigDecimal("7085.26"));

    static String fmt(List<Appropriation.Allocation> a) {
        return a.stream().map(x -> x.bucket() + ":" + x.component() + (x.ref() == null ? "" : "#" + x.ref()) + "="
                + x.amount().toPlainString()).collect(Collectors.joining(", "));
    }

    @Test
    void exactCurrentInstalmentInterestFirst() {
        var a = Appropriation.allocate(new BigDecimal("10271.08"), JAN5, List.of(I1), List.of());
        assertThat(fmt(a)).isEqualTo("CURRENT:INTEREST#1=3253.08, CURRENT:PRINCIPAL#1=7018.00");
    }

    @Test
    void partialPaymentCoversInterestThenPartPrincipal() {
        var a = Appropriation.allocate(new BigDecimal("5000.00"), JAN5, List.of(I1), List.of());
        assertThat(fmt(a)).isEqualTo("CURRENT:INTEREST#1=3253.08, CURRENT:PRINCIPAL#1=1746.92"); // 5000 - 3253.08
    }

    @Test
    void multipleOverdueAllInterestBeforeAnyPrincipal() {
        // paid on Mar 5: instalments 1 and 2 overdue -> interest 1, interest 2, then principal 1, principal 2
        var a = Appropriation.allocate(new BigDecimal("8000.00"), MAR5, List.of(I2, I1), List.of());
        // 8000 - 3253.08 - 2807.74 = 1939.18 left for principal of #1
        assertThat(fmt(a)).isEqualTo("OVERDUE:INTEREST#1=3253.08, OVERDUE:INTEREST#2=2807.74, OVERDUE:PRINCIPAL#1=1939.18");
    }

    @Test
    void chargesFirstThenOverdueThenCurrentThenExcess() {
        var bounce = new ChargeDue(9, JAN5, new BigDecimal("590.00")); // 500 bounce + 18% GST
        var a = Appropriation.allocate(new BigDecimal("21000.00"), FEB5, List.of(I1, I2), List.of(bounce));
        // 590 + 3253.08 + 7018.00 (overdue #1) + 2807.74 + 7085.26 (current #2) = 20754.08 -> excess 245.92
        assertThat(fmt(a)).isEqualTo("CHARGES:CHARGE#9=590.00, OVERDUE:INTEREST#1=3253.08, OVERDUE:PRINCIPAL#1=7018.00, "
                + "CURRENT:INTEREST#2=2807.74, CURRENT:PRINCIPAL#2=7085.26, EXCESS:EXCESS=245.92");
        assertThat(a.stream().map(Appropriation.Allocation::amount).reduce(BigDecimal.ZERO, BigDecimal::add))
                .isEqualByComparingTo("21000.00");
    }

    @Test
    void futureInstalmentsAreNotTouched() {
        var a = Appropriation.allocate(new BigDecimal("100.00"), JAN5.minusDays(1), List.of(I1), List.of());
        assertThat(fmt(a)).isEqualTo("EXCESS:EXCESS=100.00");
    }
}
