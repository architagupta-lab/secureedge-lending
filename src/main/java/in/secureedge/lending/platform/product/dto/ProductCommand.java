package in.secureedge.lending.platform.product.dto;

import java.math.BigDecimal;
import java.time.LocalDate;

/** Create / update input for a product version. */
public record ProductCommand(String code, String name, String category, boolean secured, BigDecimal minAmount,
        BigDecimal maxAmount, int minTenureMonths, int maxTenureMonths, String interestType, String interestMethod,
        String benchmark, BigDecimal spread, BigDecimal cardRate, String emiRounding, LocalDate effectiveFrom,
        LocalDate effectiveTo, boolean active, BigDecimal maxFoir, BigDecimal maxLtv) {
}
