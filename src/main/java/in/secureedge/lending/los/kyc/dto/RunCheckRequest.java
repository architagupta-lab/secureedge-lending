package in.secureedge.lending.los.kyc.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

/** accountNumber + ifsc are required for PENNY_DROP; ifsc for IFSC. */
public record RunCheckRequest(
        @NotNull Long applicantId,
        @Pattern(regexp = "^[0-9]{9,18}$", message = "Account number must be 9-18 digits") String accountNumber,
        @Pattern(regexp = "^[A-Za-z]{4}0[A-Za-z0-9]{6}$", message = "Invalid IFSC") String ifsc) {

    @Override
    public String toString() {
        return "RunCheckRequest[applicantId=" + applicantId + "]";
    }
}
