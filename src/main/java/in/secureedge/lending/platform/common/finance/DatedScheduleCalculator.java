package in.secureedge.lending.platform.common.finance;

import in.secureedge.lending.platform.common.money.Money;
import in.secureedge.lending.platform.common.money.Rate;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

/**
 * Repayment schedule with due dates and broken-period interest (Blueprint 10.1-10.2).
 *
 * <p>Convention (documented, golden-tested): the first EMI cycle is always a full month. Its start is the
 * first EMI day on/after the disbursal date; the first EMI is one month later. Broken-period interest
 * (BPI) = principal x annual rate x days(disbursal -> cycle start) / 365, added to the first instalment.
 * Instalment interest otherwise follows {@link ScheduleCalculator} (monthly rate, last instalment clears
 * the balance). EMI day 29-31 falls back to the month's last day.
 */
public final class DatedScheduleCalculator {

    private DatedScheduleCalculator() {
    }

    public record Row(int number, LocalDate dueDate, Money opening, Money interest, Money principal, Money emi,
            Money closing) {
    }

    public record DatedSchedule(LocalDate firstDueDate, LocalDate maturityDate, long bpiDays, Money bpi, List<Row> rows,
            Money totalInterest) {
    }

    public static DatedSchedule build(Money principal, Rate rate, int months, Money emi, LocalDate disbursalDate,
            int emiDay) {
        LocalDate cycleStart = onDay(disbursalDate, emiDay);
        if (cycleStart.isBefore(disbursalDate)) {
            cycleStart = onDay(disbursalDate.plusMonths(1), emiDay);
        }
        LocalDate first = onDay(cycleStart.plusMonths(1), emiDay);
        long bpiDays = ChronoUnit.DAYS.between(disbursalDate, cycleStart);
        BigDecimal bpi = principal.amount().multiply(rate.annualPercent()).multiply(BigDecimal.valueOf(bpiDays))
                .divide(BigDecimal.valueOf(36500), 2, RoundingMode.HALF_UP);
        var base = ScheduleCalculator.build(principal, rate, months, emi);
        List<Row> rows = new ArrayList<>(months);
        BigDecimal totalInterest = BigDecimal.ZERO;
        for (var i : base.instalments()) {
            Money interest = i.number() == 1 ? i.interest().plus(Money.of(bpi)) : i.interest();
            Money instalment = i.number() == 1 ? i.emi().plus(Money.of(bpi)) : i.emi();
            rows.add(new Row(i.number(), onDay(first.plusMonths(i.number() - 1L), emiDay), i.opening(), interest,
                    i.principal(), instalment, i.closing()));
            totalInterest = totalInterest.add(interest.amount());
        }
        return new DatedSchedule(first, rows.get(rows.size() - 1).dueDate(), bpiDays, Money.of(bpi), rows,
                Money.of(totalInterest));
    }

    /**
     * Continuation schedule after a part-prepayment / reschedule: instalments numbered from {@code firstNo},
     * first due on {@code firstDue}, no broken-period interest (the running period is already scheduled).
     */
    public static DatedSchedule continuing(Money principal, Rate rate, int months, Money emi, LocalDate firstDue,
            int emiDay, int firstNo) {
        var base = ScheduleCalculator.build(principal, rate, months, emi);
        List<Row> rows = new ArrayList<>(months);
        BigDecimal totalInterest = BigDecimal.ZERO;
        for (var i : base.instalments()) {
            rows.add(new Row(firstNo + i.number() - 1, onDay(firstDue.plusMonths(i.number() - 1L), emiDay), i.opening(),
                    i.interest(), i.principal(), i.emi(), i.closing()));
            totalInterest = totalInterest.add(i.interest().amount());
        }
        return new DatedSchedule(firstDue, rows.get(rows.size() - 1).dueDate(), 0, Money.ZERO, rows, Money.of(totalInterest));
    }

    private static LocalDate onDay(LocalDate monthOf, int day) {
        return monthOf.withDayOfMonth(Math.min(day, monthOf.lengthOfMonth()));
    }
}
