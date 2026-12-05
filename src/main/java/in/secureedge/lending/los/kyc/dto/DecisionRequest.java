package in.secureedge.lending.los.kyc.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Officer decision on a REVIEW / overridable result. Remarks are mandatory (evidence for audit). */
public record DecisionRequest(@NotBlank @Pattern(regexp = "ACCEPTED|REJECTED") String decision,
        @NotBlank @Size(min = 5, max = 500) String remarks) {
}
