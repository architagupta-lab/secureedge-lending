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

    List<OpenCharge> open(Long loanId);

    void pay(Long chargeId, BigDecimal amount);

    void unpay(Long chargeId, BigDecimal amount);

    /** Marks every open charge WAIVED (technical write-off - the ledger CHARGE balance is written off separately). */
    void writeOffOpen(Long loanId);

    record OpenCharge(Long id, String code, LocalDate leviedOn, BigDecimal outstanding) {
    }
}
