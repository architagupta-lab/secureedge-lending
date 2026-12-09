package in.secureedge.lending.platform.customer.service;

import in.secureedge.lending.platform.common.util.Masking;
import in.secureedge.lending.platform.common.util.PiiCrypto;
import in.secureedge.lending.platform.customer.api.CustomerApi;
import in.secureedge.lending.platform.customer.api.CustomerSummaryDto;
import in.secureedge.lending.platform.customer.api.CustomerVerificationData;
import in.secureedge.lending.platform.customer.api.IndividualCustomerData;
import in.secureedge.lending.platform.customer.model.Customer;
import in.secureedge.lending.platform.customer.repository.CustomerRepository;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Customer master use-cases: dedupe by PAN, CIF creation and masked lookups. */
@Service
@RequiredArgsConstructor
public class CustomerService implements CustomerApi {

    private final CustomerRepository customers;
    private final PiiCrypto crypto;
    private final CustomerAddressService addressService;

    @Override
    @Transactional
    public Long findOrCreateIndividual(IndividualCustomerData d) {
        String pan = d.pan().trim().toUpperCase(Locale.ROOT);
        String mobileHash = crypto.hash(d.mobile());
        return customers.findByPanHash(crypto.hash(pan))
                .map(existing -> {
                    existing.fillMissingContact(d.mobile(), mobileHash, d.email());
                    return existing.getId();
                })
                .orElseGet(() -> customers.save(Customer.individual(
                        "CIF%010d".formatted(customers.nextCifNumber()), d.name().trim(), d.dob(), pan,
                        crypto.hash(pan), d.mobile(), mobileHash, d.email())).getId());
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Long> findIdByPan(String pan) {
        return customers.findByPanHash(crypto.hash(pan)).map(Customer::getId);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<CustomerSummaryDto> findById(Long id) {
        return customers.findById(id).map(CustomerService::toDto);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<CustomerVerificationData> findForVerification(Long id) {
        return customers.findById(id)
                .map(c -> new CustomerVerificationData(c.getId(), c.getName(), c.getDob(), c.getPan(), c.getMobile()));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<in.secureedge.lending.platform.customer.api.CustomerContact> contactFor(Long id) {
        return customers.findById(id).map(c -> new in.secureedge.lending.platform.customer.api.CustomerContact(c.getId(),
                c.getName(), c.getMobile(), c.getEmail()));
    }

    @Override
    @Transactional(readOnly = true)
    public List<Long> idsByMobile(String mobile) {
        return mobile == null || mobile.isBlank() ? List.of()
                : customers.findTop20ByMobileHash(crypto.hash(mobile)).stream().map(Customer::getId).toList();
    }

    @Override
    public in.secureedge.lending.platform.customer.api.AddressDto saveAddress(Long customerId,
            in.secureedge.lending.platform.customer.api.AddressData data, String reason) {
        return addressService.save(customerId, data, reason);
    }

    @Override
    public List<in.secureedge.lending.platform.customer.api.AddressDto> addresses(Long customerId) {
        return addressService.list(customerId);
    }

    @Override
    public Optional<in.secureedge.lending.platform.customer.api.AddressDto> communicationAddress(Long customerId) {
        return addressService.communication(customerId);
    }

    /** Dedupe search by exact PAN or mobile (Blueprint 9.1 POST /customers/search). */
    @Transactional(readOnly = true)
    public List<CustomerSummaryDto> search(String pan, String mobile) {
        if (pan != null && !pan.isBlank()) {
            return customers.findByPanHash(crypto.hash(pan)).map(CustomerService::toDto).stream().toList();
        }
        if (mobile != null && !mobile.isBlank()) {
            return customers.findTop20ByMobileHash(crypto.hash(mobile)).stream().map(CustomerService::toDto).toList();
        }
        return List.of();
    }

    static CustomerSummaryDto toDto(Customer c) {
        return new CustomerSummaryDto(c.getId(), c.getCifNo(), c.getType().name(), c.getName(), c.getDob(),
                Masking.last4(c.getPan()), Masking.last4(c.getMobile()), Masking.email(c.getEmail()));
    }
}
