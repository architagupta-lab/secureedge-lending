package in.secureedge.lending.platform.masters.api;

/** Pincode master entry. {@code negativeArea}: the bank does not take new applications from this pincode. */
public record PincodeDto(String pincode, String city, String district, String stateCode, String stateName,
        boolean serviceable, boolean negativeArea, String negativeReason, boolean active) {
}
