package in.secureedge.lending.los.kyc.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record RejectRequest(@NotBlank String reasonCode, @Size(max = 500) String remarks) {
}
