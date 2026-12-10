package in.secureedge.lending.platform.customer.repository;

import in.secureedge.lending.platform.customer.model.Customer;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface CustomerRepository extends JpaRepository<Customer, Long> {

    java.util.Optional<Customer> findByCkycNo(String ckycNo);


    Optional<Customer> findByPanHash(String panHash);

    List<Customer> findTop20ByMobileHash(String mobileHash);

    @Query(value = "select nextval('cus_cif_seq')", nativeQuery = true)
    long nextCifNumber();
}
