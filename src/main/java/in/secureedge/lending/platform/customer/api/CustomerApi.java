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
}
