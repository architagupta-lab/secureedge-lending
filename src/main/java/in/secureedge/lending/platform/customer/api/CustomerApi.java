package in.secureedge.lending.platform.customer.api;

import java.util.Optional;

/** Customer master access. Returned DTOs carry masked PII only. */
public interface CustomerApi {

    /**
     * Finds the individual customer by PAN or creates one. Existing KYC data (name, DOB, PAN) is
     * never overwritten here; blank contact fields are filled in.
     *
     * @return customer id
     */
    Long findOrCreateIndividual(IndividualCustomerData data);

    Optional<Long> findIdByPan(String pan);

    Optional<CustomerSummaryDto> findById(Long id);

    /** Unmasked PAN / mobile for KYC providers only (see CustomerVerificationData). */
    Optional<CustomerVerificationData> findForVerification(Long id);

    /** Unmasked mobile / e-mail for message delivery only (see CustomerContact). */
    Optional<CustomerContact> contactFor(Long id);

    /** Customers registered with this mobile number (inbound WhatsApp / call identification). */
    java.util.List<Long> idsByMobile(String mobile);

    /**
     * Adds or replaces the customer's address of {@code data.type()} (task 38). The pincode must be active in the pincode
     * master; city / district / state are taken from it. The first address becomes the communication address.
     * Fails (ADDR-104) while an {@link AddressChangeGuard} blocks changes. Unchanged data is a no-op.
     *
     * @param reason required when an existing address is replaced (audited)
     */
    AddressDto saveAddress(Long customerId, AddressData data, String reason);

    java.util.List<AddressDto> addresses(Long customerId);

    /**
     * Task 40: records the CKYC number confirmed by a CKYC download. A CKYC number belongs to one person: when it is
     * already on another customer the number is not linked and that customer's CIF is returned (duplicate customer to
     * be merged by operations).
     *
     * @return empty when linked (or already linked), else the CIF of the customer that holds the number
     */
    Optional<String> linkCkyc(Long customerId, String ckycNumber);

    /** Where letters and notices go: the communication address (falls back to CURRENT). */
    Optional<AddressDto> communicationAddress(Long customerId);

    /**
     * DPDP erasure after retention (called by the privacy module only): name, DOB, PAN, mobile, e-mail, CKYC number and
     * street address removed; the CIF row stays as the record key. @return false when the customer does not exist
     */
    boolean erase(Long customerId);

    boolean isErased(Long customerId);
}
