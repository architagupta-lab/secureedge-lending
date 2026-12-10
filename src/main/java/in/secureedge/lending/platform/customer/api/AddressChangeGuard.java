package in.secureedge.lending.platform.customer.api;

import java.util.Optional;

/**
 * Implemented by modules whose signed documents print a customer's address (LOS: between sanction and disbursal the
 * sanction letter, agreement and DP note carry it). The customer module asks every guard before an address changes.
 */
public interface AddressChangeGuard {

    /** @return why the customer's addresses cannot change now, or empty when they can */
    Optional<String> blockReason(Long customerId);
}
