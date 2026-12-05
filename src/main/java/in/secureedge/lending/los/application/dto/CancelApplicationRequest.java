package in.secureedge.lending.los.application.dto;

import in.secureedge.lending.los.application.dto.Commands.Cancel;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Body of POST /api/v1/los/applications/{id}/cancel. Reason code from mst_reason_code(CANCELLATION). */
public record CancelApplicationRequest(@NotBlank String reasonCode, @Size(max = 500) String remarks) {

    public Cancel toCommand() {
        return new Cancel(reasonCode, remarks);
    }
}
