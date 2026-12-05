package in.secureedge.lending.platform.product.controller;

import in.secureedge.lending.platform.product.dto.ProductCommand;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.math.BigDecimal;
import java.time.LocalDate;

record ProductRequest(
        @NotBlank @Pattern(regexp = "^[A-Z0-9_]{2,30}$", message = "UPPER_SNAKE_CASE, 2-30 chars") String code,
        @NotBlank String name,
        @NotBlank @Pattern(regexp = "PERSONAL|HOME|GOLD|KCC|MSME|VEHICLE") String category,
        boolean secured,
        @NotNull @DecimalMin("1000.00") BigDecimal minAmount,
        @NotNull @DecimalMin("1000.00") BigDecimal maxAmount,
        @Min(1) @Max(480) int minTenureMonths,
        @Min(1) @Max(480) int maxTenureMonths,
        @NotBlank @Pattern(regexp = "FIXED|FLOATING") String interestType,
        @NotBlank @Pattern(regexp = "REDUCING|FLAT") String interestMethod,
        String benchmark,
        BigDecimal spread,
        @NotNull @DecimalMin("0.0") @DecimalMax("60.0") BigDecimal cardRate,
        @NotBlank String emiRounding,
        @NotNull LocalDate effectiveFrom,
        LocalDate effectiveTo,
        boolean active,
        @NotNull @DecimalMin("0.05") @DecimalMax("1.00") BigDecimal maxFoir,
        @DecimalMin("0.05") @DecimalMax("1.00") BigDecimal maxLtv) {

    ProductCommand toCommand() {
        return new ProductCommand(code, name, category, secured, minAmount, maxAmount, minTenureMonths,
                maxTenureMonths, interestType, interestMethod, benchmark, spread, cardRate, emiRounding,
                effectiveFrom, effectiveTo, active, maxFoir, maxLtv);
    }
}
