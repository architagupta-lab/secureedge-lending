package in.secureedge.lending.los.application.repository;

import in.secureedge.lending.los.application.enums.ApplicationStatus;
import in.secureedge.lending.los.application.model.LoanApplication;

import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

public interface LoanApplicationRepository
        extends JpaRepository<LoanApplication, Long>, JpaSpecificationExecutor<LoanApplication> {

    /** Row lock for state-changing use-cases (submit, cancel, approve...). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from LoanApplication a where a.id = :id")
    Optional<LoanApplication> findByIdForUpdate(Long id);

    /**
     * Duplicate check (Blueprint 4.1): same customer (PAN) + same product with an open application.
     * Draft applications count as open.
     */
    @Query("""
            select a.applicationNo from LoanApplication a
            where a.primaryCustomerId = :customerId and a.productCode = :productCode
              and a.status not in :finalStatuses and (:excludeId is null or a.id <> :excludeId)""")
    Optional<String> findOpenDuplicate(Long customerId, String productCode,
            Collection<ApplicationStatus> finalStatuses, Long excludeId);

    /** Applications in these statuses where the customer is an applicant of any role (task 38 address lock). */
    @Query("""
            select a.applicationNo from LoanApplication a join a.applicants ap
            where ap.customerId = :customerId and a.status in :statuses order by a.id""")
    java.util.List<String> findApplicationNosOfApplicant(Long customerId, Collection<ApplicationStatus> statuses);
}
