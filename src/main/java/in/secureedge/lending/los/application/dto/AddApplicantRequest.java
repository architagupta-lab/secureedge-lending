package in.secureedge.lending.los.application.dto;

import in.secureedge.lending.los.application.dto.Commands.AddApplicant;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

/** Body of POST /api/v1/los/applications/{id}/applicants. */
public record AddApplicantRequest(
        @NotBlank @Pattern(regexp = "CO_APPLICANT|GUARANTOR") String role,
        @NotBlank String relationship,
        boolean incomeConsidered,
        @NotNull @Valid PersonRequest person) {

    public AddApplicant toCommand() {
        return new AddApplicant(role, relationship, incomeConsidered, person.toData());
    }
}
