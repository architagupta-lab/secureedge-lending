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

    /** Interest type and benchmark of a product version (FLOATING loans reset with their benchmark). */
    Optional<RateTerms> rateTerms(Long productId);

    /** The APPROVED benchmark rate in force on {@code onDate} (latest effective_from on or before it). */
    Optional<BenchmarkRate> benchmarkRate(String benchmark, LocalDate onDate);

    record RateTerms(String interestType, String benchmark, java.math.BigDecimal spread) {
    }

    record BenchmarkRate(Long id, String benchmark, java.math.BigDecimal rate, LocalDate effectiveFrom) {
    }

    /** @param value percent for PERCENT, rupees for FLAT */
    /** Charge master entry (cfg_charge_type). */
    Optional<ChargeTypeDto> chargeType(String code);

    /** The active charge type issued with copies of {@code documentType} (NOC, SOA, ...), if any. */
    Optional<ChargeTypeDto> chargeTypeForDocument(String documentType);

    /** Active charge codes levied at {@code levyPoint} (e.g. DISBURSAL) - the product decides which of them apply. */
    java.util.List<String> chargeCodesAt(String levyPoint);

    /** The product's active charges as told to the customer (schedule of charges document, KFS). */
    java.util.List<ScheduleLine> scheduleOfCharges(String productCode);

    /** @param value percent for PERCENT, rupees for FLAT */
    record ScheduleLine(String chargeCode, String name, String description, String levyPoint, String calcType,
            java.math.BigDecimal value, java.math.BigDecimal minAmount, java.math.BigDecimal maxAmount,
            boolean gstApplicable) {
    }

    /**
     * @param levyPoint SANCTION, DISBURSAL, EOD_OVERDUE, NACH_BOUNCE, FORECLOSURE, PREPAYMENT, DUE_DATE_CHANGE, DOCUMENT_ISSUE, MANUAL
     * @param freePerYear free copies per financial year (document charges only)
     */
    record ChargeTypeDto(String code, String name, String description, String levyPoint, String documentType,
            Integer freePerYear, boolean manualAllowed, boolean gstDefault, boolean active) {
    }

    record ChargeDto(String chargeCode, String calcType, java.math.BigDecimal value, java.math.BigDecimal minAmount,
            java.math.BigDecimal maxAmount, boolean gstApplicable) {
    }
}
