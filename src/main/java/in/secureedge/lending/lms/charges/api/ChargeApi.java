package in.secureedge.lending.lms.charges.api;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

public interface ChargeApi {

    /**
     * Levies a configured charge (cfg_product_charge) once per {@code dedupKey} (e.g. "BOUNCE:presentation 17").
     * @return the charge id, or empty when not configured for the product / already levied
     */
    Optional<Long> levy(Long loanId, String productCode, String chargeCode, String dedupKey, BigDecimal base,
            LocalDate valueDate);

    /**
     * Levies every charge the product has configured among the charge master's codes for {@code levyPoint} (e.g. DISBURSAL,
     * DUE_DATE_CHANGE), each once per {@code dedupPrefix + ":" + code}. @return ids of the charges levied now
     */
    List<Long> levyAt(String levyPoint, Long loanId, String productCode, String dedupPrefix, BigDecimal base,
            LocalDate valueDate);

    /** What a configured charge would come to on {@code base} (FLAT ignores the base), without levying it. */
    Optional<Quote> quote(String productCode, String chargeCode, BigDecimal base);

    List<OpenCharge> open(Long loanId);

    void pay(Long chargeId, BigDecimal amount);

    void unpay(Long chargeId, BigDecimal amount);

    /** Marks every open charge WAIVED (technical write-off - the ledger CHARGE balance is written off separately). */
    void writeOffOpen(Long loanId);

    record Quote(String calcType, BigDecimal amount, BigDecimal gst) {
        public BigDecimal total() {
            return amount.add(gst);
        }
    }

    record OpenCharge(Long id, String code, LocalDate leviedOn, BigDecimal outstanding) {
    }
}
