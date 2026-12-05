package in.secureedge.lending.los.application.dto;

import in.secureedge.lending.los.application.dto.Commands.UpdateDraft;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;

/** Body of PUT /api/v1/los/applications/{id} (draft auto-save). */
public record UpdateApplicationRequest(
        @NotBlank String productCode,
        @NotNull @DecimalMin("1.00") @Digits(integer = 16, fraction = 2) BigDecimal requestedAmount,
        @Min(1) @Max(480) int tenureMonths,
        @NotBlank String purpose,
        @Pattern(regexp = "SALARIED|SELF_EMPLOYED|AGRI") String employmentType,
        @Size(max = 150) String employer,
        @DecimalMin("0.00") @Digits(integer = 16, fraction = 2) BigDecimal monthlyIncome) {

    public UpdateDraft toCommand() {
        return new UpdateDraft(productCode, requestedAmount, tenureMonths, purpose, employmentType, employer,
                monthlyIncome);
    }
}
