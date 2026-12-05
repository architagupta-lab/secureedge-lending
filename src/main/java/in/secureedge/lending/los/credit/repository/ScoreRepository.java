package in.secureedge.lending.los.credit.repository;

import in.secureedge.lending.los.credit.model.ScoreRecord;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ScoreRepository extends JpaRepository<ScoreRecord, Long> {
    Optional<ScoreRecord> findFirstByApplicationIdOrderByIdDesc(Long applicationId);
}
