package in.secureedge.lending.platform.privacy.api;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * A module that keeps personal data under a retention rule (DPDP: keep only as long as the purpose or the law needs it).
 * The privacy module erases a customer only when every holder's {@link #retainUntil} has passed, then calls
 * {@link #erase} on each holder and finally anonymises the customer master.
 */
public interface PersonalDataHolder {

    /** Short name shown in the retention view, e.g. "Loans and applications". */
    String name();

    /**
     * Until when this module must keep the customer's data ({@link Instant#MAX} while business is open or the law requires
     * it indefinitely for now); empty when the module holds nothing for the customer.
     */
    Optional<Instant> retainUntil(Long customerId);

    /** Customers whose retention in this module is over at {@code now} (not yet erased), at most {@code limit}. */
    List<Long> erasureCandidates(Instant now, int limit);

    /** Erases / anonymises this module's personal data of the customer. @return rows and files changed */
    int erase(Long customerId);
}
