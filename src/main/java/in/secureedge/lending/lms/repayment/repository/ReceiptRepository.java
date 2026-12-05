package in.secureedge.lending.lms.repayment.repository;

import in.secureedge.lending.lms.repayment.model.Receipt;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ReceiptRepository extends JpaRepository<Receipt, Long> {

    Optional<Receipt> findByIdempotencyKey(String key);

    boolean existsByModeAndExternalRef(String mode, String externalRef);

    List<Receipt> findByLoanAccountIdOrderByIdDesc(Long loanAccountId);
}
