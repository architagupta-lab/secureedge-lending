package in.secureedge.lending.platform.common.finance;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;

/**
 * Foreclosure quote (Blueprint 10.10). Pure, golden-tested.
 * total = principal outstanding + dues (interest + principal raised, unpaid) + charges due
 *       + broken-period interest (principal outstanding x ROI x days(from -> quote date) / 365)
 *       + foreclosure charge (+ GST) - excess held.
 * RBI: no foreclosure / prepayment charge on floating-rate term loans to individuals (non-business) -
 * enforced here, not left to configuration.
 */
public final class ForeclosureCalculator {

    private ForeclosureCalculator() {
    }

    /** @param interestFrom last raised due date, or the disbursal date before the first due */
    public record Input(BigDecimal principalOutstanding, BigDecimal duesOutstanding, BigDecimal chargesDue,
            BigDecimal excess, BigDecimal roi, LocalDate interestFrom, LocalDate quoteDate, boolean floatingRate,
            boolean individualBorrower, BigDecimal chargePercent, BigDecimal gstPercent) {
    }

    public record Quote(BigDecimal principal, BigDecimal dues, BigDecimal charges, long interestDays,
            BigDecimal brokenInterest, BigDecimal foreclosureCharge, BigDecimal foreclosureGst, BigDecimal excess,
            BigDecimal total, boolean chargeWaivedByRegulation) {
    }

    public static Quote quote(Input in) {
        long days = Math.max(0, ChronoUnit.DAYS.between(in.interestFrom(), in.quoteDate()));
        BigDecimal interest = in.principalOutstanding().multiply(in.roi()).multiply(BigDecimal.valueOf(days))
                .divide(BigDecimal.valueOf(36500), 2, RoundingMode.HALF_UP);
        boolean waived = in.floatingRate() && in.individualBorrower();
        BigDecimal charge = BigDecimal.ZERO;
        BigDecimal gst = BigDecimal.ZERO;
        if (!waived && in.chargePercent() != null && in.chargePercent().signum() > 0) {
            charge = in.principalOutstanding().multiply(in.chargePercent()).divide(BigDecimal.valueOf(100), 0, RoundingMode.HALF_UP);
            gst = charge.multiply(in.gstPercent()).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
        }
        BigDecimal total = in.principalOutstanding().add(in.duesOutstanding()).add(in.chargesDue()).add(interest)
                .add(charge).add(gst).subtract(in.excess());
        return new Quote(in.principalOutstanding(), in.duesOutstanding(), in.chargesDue(), days, interest,
                charge.setScale(2), gst, in.excess(), total.max(BigDecimal.ZERO), waived);
    }
}
