package in.secureedge.lending.los.application.dto;

import in.secureedge.lending.los.application.dto.Commands.PersonData;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Past;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;

/** Applicant / co-applicant / guarantor details. Format checks only; business checks are in services. */
public record PersonRequest(
        @NotBlank @Size(max = 150) @Pattern(regexp = "^[A-Za-z .'-]+$", message = "Letters, spaces, . ' - only")
        String name,
        @NotNull @Past LocalDate dob,
        @NotBlank @Pattern(regexp = "^[A-Z]{5}[0-9]{4}[A-Z]$", message = "Invalid PAN format") String pan,
        @NotBlank @Pattern(regexp = "^[6-9][0-9]{9}$", message = "Invalid mobile number") String mobile,
        @Email @Size(max = 150) String email,
        @Pattern(regexp = "SALARIED|SELF_EMPLOYED|AGRI") String employmentType,
        @Size(max = 150) String employer,
        @DecimalMin("0.00") @Digits(integer = 16, fraction = 2) BigDecimal monthlyIncome,
        @jakarta.validation.Valid AddressRequest address) {

    public PersonData toData() {
        return new PersonData(name, dob, pan, mobile, email, employmentType, employer, monthlyIncome,
                address == null ? null : address.toData());
    }

    @Override
    public String toString() {
        return "PersonRequest[masked]";
    }
}
