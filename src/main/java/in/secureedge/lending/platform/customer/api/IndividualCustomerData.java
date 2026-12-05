package in.secureedge.lending.platform.customer.api;

import java.time.LocalDate;

/** Raw input for an individual customer. Contains unmasked PII: never log or audit this object. */
public record IndividualCustomerData(String name, LocalDate dob, String pan, String mobile, String email) {

    @Override
    public String toString() {
        return "IndividualCustomerData[masked]";
    }
}
