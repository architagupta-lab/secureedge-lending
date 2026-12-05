package in.secureedge.lending.los.application.dto;

import in.secureedge.lending.los.application.dto.Commands.CreateApplication;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.math.BigDecimal;

/** Body of POST /api/v1/los/applications (Blueprint 9.4). */
public record CreateApplicationRequest(
        @NotBlank @Pattern(regexp = "BRANCH|BC|ONLINE") String channel,
        @NotBlank String productCode,
        @NotBlank String branchCode,
        @NotNull @DecimalMin("1.00") @Digits(integer = 16, fraction = 2) BigDecimal requestedAmount,
        @Min(1) @Max(480) int tenureMonths,
        @NotBlank String purpose,
        @NotNull @Valid PersonRequest primaryApplicant) {

    public CreateApplication toCommand() {
        return new CreateApplication(channel, productCode, branchCode, requestedAmount, tenureMonths, purpose,
                primaryApplicant.toData());
    }
}
