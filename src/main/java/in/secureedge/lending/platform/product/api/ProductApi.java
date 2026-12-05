package in.secureedge.lending.platform.product.api;

import java.time.LocalDate;
import java.util.Optional;

/** Product configuration lookup for LOS / LMS. */
public interface ProductApi {

    /** The product version effective on {@code onDate} (business date), if active. */
    Optional<ProductDto> findEffective(String code, LocalDate onDate);

    Optional<ProductDto> findById(Long id);

    /** Charge configuration (cfg_product_charge), e.g. PROCESSING_FEE. */
    Optional<ChargeDto> findCharge(String productCode, String chargeCode);

    /** @param value percent for PERCENT, rupees for FLAT */
    record ChargeDto(String chargeCode, String calcType, java.math.BigDecimal value, java.math.BigDecimal minAmount,
            java.math.BigDecimal maxAmount, boolean gstApplicable) {
    }
}
