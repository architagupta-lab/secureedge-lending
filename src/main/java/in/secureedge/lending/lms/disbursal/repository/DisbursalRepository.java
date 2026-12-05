package in.secureedge.lending.lms.disbursal.repository;

import in.secureedge.lending.lms.disbursal.model.Disbursal;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DisbursalRepository extends JpaRepository<Disbursal, Long> {

    Optional<Disbursal> findByIdempotencyKey(String key);

    List<Disbursal> findByLoanAccountIdOrderByIdAsc(Long loanAccountId);
}
