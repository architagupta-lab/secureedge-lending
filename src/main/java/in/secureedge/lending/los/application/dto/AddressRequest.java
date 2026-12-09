package in.secureedge.lending.los.application.dto;

import in.secureedge.lending.platform.customer.api.AddressData;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Applicant's current address on the application (task 38). City and state come from the pincode master. */
public record AddressRequest(
        @NotBlank @Size(min = 3, max = 200) String line1,
        @Size(max = 200) String line2,
        @Size(max = 100) String landmark,
        @NotBlank @Pattern(regexp = "^[1-9][0-9]{5}$", message = "6-digit pincode") String pincode) {

    public AddressData toData() {
        return new AddressData("CURRENT", line1, line2, landmark, pincode);
    }

    @Override
    public String toString() {
        return "AddressRequest[pincode=" + pincode + "]";
    }
}
