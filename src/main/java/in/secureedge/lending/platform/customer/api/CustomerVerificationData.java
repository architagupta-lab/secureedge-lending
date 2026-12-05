package in.secureedge.lending.platform.customer.api;

import java.time.LocalDate;

/**
 * UNMASKED identity data, only for sending to verification providers. Never log, audit or return
 * this from an API. {@link #toString()} is masked as a safety net.
 */
public record CustomerVerificationData(Long customerId, String name, LocalDate dob, String pan, String mobile) {

    @Override
    public String toString() {
        return "CustomerVerificationData[customerId=" + customerId + ", masked]";
    }
}
