package in.secureedge.lending.los.credit.repository;

import in.secureedge.lending.los.credit.model.EligibilityRecord;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface EligibilityRepository extends JpaRepository<EligibilityRecord, Long> {
    Optional<EligibilityRecord> findFirstByApplicationIdOrderByIdDesc(Long applicationId);
}
