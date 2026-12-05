package in.secureedge.lending.los.application.dto;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;

public record EmiCalculatorRequest(
        @NotNull @DecimalMin("1000.00") @DecimalMax("1000000000.00") @Digits(integer = 12, fraction = 2) BigDecimal principal,
        @NotNull @DecimalMin("0.0") @DecimalMax("60.0") BigDecimal annualRatePercent,
        @Min(1) @Max(480) int tenureMonths) {
}
