package in.secureedge.lending.platform.customer.repository;

import in.secureedge.lending.platform.customer.model.CustomerAddress;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CustomerAddressRepository extends JpaRepository<CustomerAddress, Long> {

    List<CustomerAddress> findByCustomerIdOrderByTypeAsc(Long customerId);

    Optional<CustomerAddress> findByCustomerIdAndType(Long customerId, CustomerAddress.Type type);

    Optional<CustomerAddress> findByCustomerIdAndCommunicationTrue(Long customerId);
}
