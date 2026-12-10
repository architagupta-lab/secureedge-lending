package in.secureedge.lending.lms.loanaccount.model;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Pure as-of arithmetic behind the backdated recompute (Phase 3 task 35). Everything is derived from value-dated
 * facts, so re-running it with no change reproduces what the nightly jobs wrote (golden tests).
 */
public final class HistoryRebuilder {

    private static final LocalDate EPOCH = LocalDate.of(1900, 1, 1);

    private HistoryRebuilder() {
    }

    /** An instalment's total demand (interest + principal). */
    public record Inst(int no, LocalDate dueDate, BigDecimal due) {
    }

    /** Signed instalment payment: receipts positive, reversals negative (a reversal carries the receipt's value date). */
    public record Paid(int no, LocalDate valueDate, BigDecimal amount) {
    }

    public record Day(LocalDate date, int dpd, BigDecimal overdue) {
    }

    /** One stored accrual row; {@code amount} and {@code cumulative} are what gets rewritten. */
    public record AccrualRow(long id, LocalDate date, BigDecimal rate, BigDecimal openingPrincipal, BigDecimal amount,
            BigDecimal cumulative) {
    }

    /** Principal movement: positive = disbursed (DR), negative = repaid (CR). */
    public record Movement(LocalDate valueDate, BigDecimal signed) {
    }

    /** DPD as of {@code d}: days since the oldest unpaid instalment due on or before d, once overdue exceeds the tolerance. */
    public static Day dpdOn(LocalDate d, List<Inst> insts, List<Paid> paid, BigDecimal tolerance) {
        BigDecimal overdue = BigDecimal.ZERO;
        LocalDate oldest = null;
        for (Inst i : insts) {
            if (i.dueDate().isAfter(d)) {
                continue;
            }
            BigDecimal out = i.due().subtract(paidBy(i.no(), d, paid));
            if (out.signum() > 0) {
                overdue = overdue.add(out);
                if (oldest == null || i.dueDate().isBefore(oldest)) {
                    oldest = i.dueDate();
                }
            }
        }
        int dpd = oldest != null && overdue.compareTo(tolerance) > 0 ? (int) ChronoUnit.DAYS.between(oldest, d) : 0;
        return new Day(d, dpd, overdue);
    }

    /** Earliest value date on which each instalment was fully paid (absent while it is not). */
    public static Map<Integer, LocalDate> clearedOn(List<Inst> insts, List<Paid> paid) {
        Map<Integer, LocalDate> out = new TreeMap<>();
        for (Inst i : insts) {
            if (i.due().signum() <= 0) {
                out.put(i.no(), i.dueDate());
                continue;
            }
            TreeMap<LocalDate, BigDecimal> byDate = new TreeMap<>();
            paid.stream().filter(p -> p.no() == i.no()).forEach(p -> byDate.merge(p.valueDate(), p.amount(), BigDecimal::add));
            BigDecimal running = BigDecimal.ZERO;
            for (var e : byDate.entrySet()) {
                running = running.add(e.getValue());
                if (running.compareTo(i.due()) >= 0) {
                    out.put(i.no(), e.getKey());
                    break;
                }
            }
        }
        return out;
    }

    /** Daily interest = principal x rate / 365 (same formula as the nightly InterestAccrualJob). */
    public static BigDecimal dailyInterest(BigDecimal principal, BigDecimal rate) {
        return principal.signum() <= 0 ? BigDecimal.ZERO
                : principal.multiply(rate).divide(BigDecimal.valueOf(36500), 2, RoundingMode.HALF_UP);
    }

    /** Outstanding principal as of {@code d} (value-dated). */
    public static BigDecimal principalOn(LocalDate d, List<Movement> movements) {
        BigDecimal p = BigDecimal.ZERO;
        for (Movement m : movements) {
            if (!m.valueDate().isAfter(d)) {
                p = p.add(m.signed());
            }
        }
        return p;
    }

    /**
     * Re-derives accrual rows dated on or after {@code from}: opening principal as-of that date, amount, and
     * the accrued-not-due cumulative (sum of amounts after the last due date on or before the row's date).
     * Rows before {@code from} are kept as stored. {@code rows} must be ordered by date.
     */
    public static List<AccrualRow> reaccrue(List<AccrualRow> rows, List<Movement> movements, List<LocalDate> dueDates,
            LocalDate from) {
        List<AccrualRow> out = new ArrayList<>();
        for (AccrualRow r : rows) {
            if (r.date().isBefore(from)) {
                out.add(r);
                continue;
            }
            BigDecimal principal = principalOn(r.date(), movements).max(BigDecimal.ZERO);
            BigDecimal amount = dailyInterest(principal, r.rate());
            LocalDate lastDue = dueDates.stream().filter(x -> !x.isAfter(r.date())).max(LocalDate::compareTo).orElse(EPOCH);
            BigDecimal prior = out.stream().filter(x -> x.date().isAfter(lastDue) && x.date().isBefore(r.date()))
                    .map(AccrualRow::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
            out.add(new AccrualRow(r.id(), r.date(), r.rate(), principal, amount, amount.add(prior)));
        }
        return out;
    }

    private static BigDecimal paidBy(int no, LocalDate d, List<Paid> paid) {
        BigDecimal s = BigDecimal.ZERO;
        for (Paid p : paid) {
            if (p.no() == no && !p.valueDate().isAfter(d)) {
                s = s.add(p.amount());
            }
        }
        return s;
    }

}
