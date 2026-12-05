package in.secureedge.lending.lms.charges.repository;

import in.secureedge.lending.lms.charges.model.Charge;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ChargeRepository extends JpaRepository<Charge, Long> {

    boolean existsByDedupKey(String dedupKey);

    List<Charge> findByLoanAccountIdOrderByLeviedOnAscIdAsc(Long loanAccountId);
}
