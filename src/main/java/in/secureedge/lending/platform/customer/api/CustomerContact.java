package in.secureedge.lending.platform.customer.api;

/**
 * UNMASKED contact details, only for delivering a customer message (communication layer). Never log, audit or return
 * this from an API; {@link #toString()} is masked as a safety net.
 */
public record CustomerContact(Long customerId, String name, String mobile, String email) {

    @Override
    public String toString() {
        return "CustomerContact[customerId=" + customerId + ", masked]";
    }
}
