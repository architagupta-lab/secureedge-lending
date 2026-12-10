package in.secureedge.lending.platform.customer.service;

import in.secureedge.lending.platform.audit.api.AuditApi;
import in.secureedge.lending.platform.common.exception.BusinessException;
import in.secureedge.lending.platform.common.exception.NotFoundException;
import in.secureedge.lending.platform.customer.api.AddressChangeGuard;
import in.secureedge.lending.platform.customer.api.AddressData;
import in.secureedge.lending.platform.customer.api.AddressDto;
import in.secureedge.lending.platform.customer.model.CustomerAddress;
import in.secureedge.lending.platform.customer.repository.CustomerAddressRepository;
import in.secureedge.lending.platform.customer.repository.CustomerRepository;
import in.secureedge.lending.platform.masters.api.MastersApi;
import in.secureedge.lending.platform.masters.api.PincodeDto;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Customer addresses (task 38). One address per type; the pincode decides city / district / state. Changes are
 * audited without the street lines (PII). Blocked while a signed document carrying the address is in progress
 * ({@link AddressChangeGuard}, e.g. LOS between sanction and disbursal).
 */
@Service
@RequiredArgsConstructor
public class CustomerAddressService {

    private static final String AUDIT = "CUS_ADDRESS";

    private final CustomerRepository customers;
    private final CustomerAddressRepository addresses;
    private final MastersApi masters;
    private final ObjectProvider<AddressChangeGuard> guards;
    private final AuditApi audit;

    @Transactional
    public AddressDto save(Long customerId, AddressData d, String reason) {
        requireCustomer(customerId);
        CustomerAddress.Type type = type(d.type());
        String line1 = clean(d.line1());
        if (line1 == null || line1.length() < 3 || line1.length() > 200) {
            throw new BusinessException("ADDR-103", "Address line 1 is required (3 to 200 characters)");
        }
        String line2 = clean(d.line2());
        String landmark = clean(d.landmark());
        if ((line2 != null && line2.length() > 200) || (landmark != null && landmark.length() > 100)) {
            throw new BusinessException("ADDR-103", "Line 2 is at most 200 and landmark at most 100 characters");
        }
        PincodeDto pin = masters.findPincode(d.pincode()).filter(PincodeDto::active)
                .orElseThrow(() -> new BusinessException("ADDR-102", "Pincode " + d.pincode()
                        + " is not in the pincode master (or is inactive)"));

        Optional<CustomerAddress> existing = addresses.findByCustomerIdAndType(customerId, type);
        if (existing.isPresent() && !existing.get().differsFrom(line1, line2, landmark, pin.pincode())) {
            return toDto(existing.get()); // same address again (e.g. repeat application): nothing to change
        }
        assertNotLocked(customerId);
        if (existing.isPresent() && (reason == null || reason.isBlank())) {
            throw new BusinessException("ADDR-106", "Give a reason for changing the " + type + " address");
        }
        Map<String, Object> before = existing.map(CustomerAddressService::auditView).orElse(null);
        CustomerAddress a = existing.orElseGet(() -> new CustomerAddress(customerId, type));
        a.change(line1, line2, landmark, pin.pincode(), pin.city(), pin.district(), pin.stateCode(), pin.stateName());
        if (addresses.findByCustomerIdAndCommunicationTrue(customerId).isEmpty()) {
            a.markCommunication(true); // first address = where letters go
        }
        addresses.saveAndFlush(a);
        Map<String, Object> after = auditView(a);
        if (reason != null && !reason.isBlank()) {
            after.put("reason", reason.trim());
        }
        audit.record(AUDIT, a.getId(), existing.isPresent() ? "UPDATE" : "CREATE", before, after);
        return toDto(a);
    }

    @Transactional(readOnly = true)
    public List<AddressDto> list(Long customerId) {
        requireCustomer(customerId);
        return addresses.findByCustomerIdOrderByTypeAsc(customerId).stream().map(CustomerAddressService::toDto).toList();
    }

    @Transactional(readOnly = true)
    public Optional<AddressDto> communication(Long customerId) {
        return addresses.findByCustomerIdAndCommunicationTrue(customerId)
                .or(() -> addresses.findByCustomerIdAndType(customerId, CustomerAddress.Type.CURRENT))
                .map(CustomerAddressService::toDto);
    }

    /** Letters and notices go to the address of this type from now on. */
    @Transactional
    public AddressDto setCommunication(Long customerId, String typeName) {
        requireCustomer(customerId);
        CustomerAddress target = addresses.findByCustomerIdAndType(customerId, type(typeName))
                .orElseThrow(() -> new NotFoundException("ADDR-404", "The customer has no " + typeName + " address"));
        if (target.isCommunication()) {
            return toDto(target);
        }
        assertNotLocked(customerId);
        Optional<CustomerAddress> old = addresses.findByCustomerIdAndCommunicationTrue(customerId);
        old.ifPresent(o -> {
            o.markCommunication(false);
            addresses.saveAndFlush(o); // the partial unique index allows one communication address at a time
        });
        target.markCommunication(true);
        addresses.saveAndFlush(target);
        audit.record(AUDIT, target.getId(), "SET_COMMUNICATION",
                old.map(o -> Map.<String, Object>of("communication", o.getType().name())).orElse(null),
                Map.of("communication", target.getType().name()));
        return toDto(target);
    }

    private void assertNotLocked(Long customerId) {
        for (AddressChangeGuard g : guards) {
            Optional<String> why = g.blockReason(customerId);
            if (why.isPresent()) {
                throw new BusinessException("ADDR-104", why.get());
            }
        }
    }

    private void requireCustomer(Long customerId) {
        if (!customers.existsById(customerId)) {
            throw new NotFoundException("CUS-404", "Customer not found");
        }
    }

    private static CustomerAddress.Type type(String name) {
        try {
            return CustomerAddress.Type.valueOf(name == null ? "" : name.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new BusinessException("ADDR-101", "Address type must be CURRENT, PERMANENT or OFFICE");
        }
    }

    private static String clean(String s) {
        return s == null || s.isBlank() ? null : s.trim().replaceAll("\\s+", " ");
    }

    /** Audit without the street lines (PII). */
    private static Map<String, Object> auditView(CustomerAddress a) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("type", a.getType().name());
        m.put("pincode", a.getPincode());
        m.put("city", a.getCity());
        m.put("state", a.getStateCode());
        m.put("communication", a.isCommunication());
        return m;
    }

    static AddressDto toDto(CustomerAddress a) {
        return new AddressDto(a.getId(), a.getCustomerId(), a.getType().name(), a.getLine1(), a.getLine2(), a.getLandmark(),
                a.getPincode(), a.getCity(), a.getDistrict(), a.getStateCode(), a.getStateName(), a.isCommunication(),
                a.getUpdatedAt() != null ? a.getUpdatedAt() : a.getCreatedAt());
    }
}
