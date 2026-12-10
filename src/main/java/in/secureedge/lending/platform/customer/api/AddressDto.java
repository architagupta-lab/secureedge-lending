package in.secureedge.lending.platform.customer.api;

import java.time.Instant;

/** A customer address (task 38). Contains the street lines: for staff screens and documents, not for logs. */
public record AddressDto(Long id, Long customerId, String type, String line1, String line2, String landmark,
        String pincode, String city, String district, String stateCode, String stateName, boolean communication,
        Instant updatedAt) {

    /** One line for letters: "line1, line2, landmark, city, district, state - pincode". */
    public String singleLine() {
        StringBuilder b = new StringBuilder(line1);
        for (String part : new String[] {line2, landmark, city, district.equalsIgnoreCase(city) ? null : district, stateName}) {
            if (part != null && !part.isBlank()) {
                b.append(", ").append(part);
            }
        }
        return b.append(" - ").append(pincode).toString();
    }

    @Override
    public String toString() {
        return "AddressDto[id=" + id + ", type=" + type + ", pincode=" + pincode + "]";
    }
}
