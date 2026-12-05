package in.secureedge.lending.platform.common.finance;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Receipt appropriation (Blueprint 5.3, default order; configurable per product later):
 * 1 charges (oldest first) -> 2 overdue interest (oldest instalment first) -> 3 overdue principal (oldest
 * first) -> 4 current interest -> 5 current principal -> 6 remainder = EXCESS.
 * "Overdue" = due date before the receipt's value date; "current" = due on the value date. Instalments
 * due after the value date are not touched (prepayment is a servicing request). Pure Java, golden-tested.
 */
public final class Appropriation {

    private Appropriation() {
    }

    /** Outstanding (not yet paid) parts of one raised instalment. */
    public record Due(int installmentNo, LocalDate dueDate, BigDecimal interest, BigDecimal principal) {
    }

    /** Outstanding charge. */
    public record ChargeDue(long chargeId, LocalDate leviedOn, BigDecimal amount) {
    }

    /** component: CHARGE, INTEREST, PRINCIPAL or EXCESS; ref = instalment no or charge id (null for EXCESS). */
    public record Allocation(String component, Long ref, BigDecimal amount, String bucket) {
    }

    public static List<Allocation> allocate(BigDecimal amount, LocalDate valueDate, List<Due> dues, List<ChargeDue> charges) {
        if (amount.signum() <= 0) {
            throw new IllegalArgumentException("Receipt amount must be positive");
        }
        List<Allocation> out = new ArrayList<>();
        BigDecimal left = amount;
        List<ChargeDue> cs = charges.stream().sorted(Comparator.comparing(ChargeDue::leviedOn)
                .thenComparingLong(ChargeDue::chargeId)).toList();
        for (ChargeDue c : cs) {
            left = take(out, left, c.amount(), "CHARGE", c.chargeId(), "CHARGES");
        }
        List<Due> sorted = dues.stream().sorted(Comparator.comparing(Due::dueDate)
                .thenComparingInt(Due::installmentNo)).toList();
        List<Due> overdue = sorted.stream().filter(d -> d.dueDate().isBefore(valueDate)).toList();
        List<Due> current = sorted.stream().filter(d -> d.dueDate().isEqual(valueDate)).toList();
        for (Due d : overdue) {
            left = take(out, left, d.interest(), "INTEREST", (long) d.installmentNo(), "OVERDUE");
        }
        for (Due d : overdue) {
            left = take(out, left, d.principal(), "PRINCIPAL", (long) d.installmentNo(), "OVERDUE");
        }
        for (Due d : current) {
            left = take(out, left, d.interest(), "INTEREST", (long) d.installmentNo(), "CURRENT");
        }
        for (Due d : current) {
            left = take(out, left, d.principal(), "PRINCIPAL", (long) d.installmentNo(), "CURRENT");
        }
        if (left.signum() > 0) {
            out.add(new Allocation("EXCESS", null, left, "EXCESS"));
        }
        return out;
    }

    private static BigDecimal take(List<Allocation> out, BigDecimal left, BigDecimal due, String component, Long ref,
            String bucket) {
        if (left.signum() <= 0 || due.signum() <= 0) {
            return left;
        }
        BigDecimal a = left.min(due);
        out.add(new Allocation(component, ref, a, bucket));
        return left.subtract(a);
    }
}
