package in.secureedge.lending.los.sanction.repository;

import in.secureedge.lending.los.sanction.model.SanctionQuery;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface SanctionQueryRepository extends JpaRepository<SanctionQuery, Long> {

    Optional<SanctionQuery> findFirstByApplicationIdOrderByIdDesc(Long applicationId);
}
