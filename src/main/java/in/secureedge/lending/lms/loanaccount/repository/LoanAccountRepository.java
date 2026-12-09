package in.secureedge.lending.lms.loanaccount.repository;

import in.secureedge.lending.lms.loanaccount.model.LoanAccount;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

public interface LoanAccountRepository extends JpaRepository<LoanAccount, Long>, JpaSpecificationExecutor<LoanAccount> {

    Optional<LoanAccount> findByApplicationId(Long applicationId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select l from LoanAccount l where l.id = :id")
    Optional<LoanAccount> findByIdForUpdate(Long id);

    @Query("select distinct l.customerId from LoanAccount l where l.status in :statuses order by l.customerId")
    java.util.List<Long> customerIdsByStatus(java.util.Collection<LoanAccount.Status> statuses);

    java.util.List<LoanAccount> findByCustomerIdAndStatusInOrderById(Long customerId, java.util.Collection<LoanAccount.Status> statuses);

    @Query("select l.id from LoanAccount l where l.status in :statuses order by l.id")
    java.util.List<Long> idsByStatus(java.util.Collection<LoanAccount.Status> statuses);

    @Query("select l.id from LoanAccount l where l.interestType = 'FLOATING' and l.benchmark = :benchmark"
            + " and l.status in :statuses order by l.id")
    java.util.List<Long> floatingIds(String benchmark, java.util.Collection<LoanAccount.Status> statuses);
}
