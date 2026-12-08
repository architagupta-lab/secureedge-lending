package in.secureedge.lending.platform.product.api;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * Snapshot of a loan product version.
 *
 * @param benchmark    external benchmark of a floating-rate product (e.g. REPO); null for fixed rate
 * @param spread       margin (%) over the benchmark; null for fixed rate
 * @param cardRate     indicative annual ROI (%) shown before credit assessment
 * @param emiRounding  NONE, NEAREST_RUPEE or UP_RUPEE
 * @param maxFoir      e.g. 0.50 = obligations incl. new EMI may use 50% of net income (Blueprint 10.6)
 * @param maxLtv       e.g. 0.80 of collateral value; null for unsecured products
 */
public record ProductDto(Long id, String code, String name, String category, boolean secured,
        BigDecimal minAmount, BigDecimal maxAmount, int minTenureMonths, int maxTenureMonths,
        String interestType, String interestMethod, String benchmark, BigDecimal spread,
        BigDecimal cardRate, String emiRounding,
        LocalDate effectiveFrom, LocalDate effectiveTo, boolean active, BigDecimal maxFoir, BigDecimal maxLtv) {
}
