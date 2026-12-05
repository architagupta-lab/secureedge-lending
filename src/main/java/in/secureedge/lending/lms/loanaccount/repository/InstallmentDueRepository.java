package in.secureedge.lending.lms.loanaccount.repository;

import in.secureedge.lending.lms.loanaccount.model.InstallmentDue;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface InstallmentDueRepository extends JpaRepository<InstallmentDue, Long> {

    List<InstallmentDue> findByLoanAccountIdOrderByDueDateAscInstallmentNoAsc(Long loanId);

    Optional<InstallmentDue> findByLoanAccountIdAndInstallmentNo(Long loanId, int no);

    boolean existsByLoanAccountIdAndInstallmentNo(Long loanId, int no);
}
