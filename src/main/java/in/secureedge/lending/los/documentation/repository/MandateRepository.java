package in.secureedge.lending.los.documentation.repository;

import in.secureedge.lending.los.documentation.model.Mandate;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface MandateRepository extends JpaRepository<Mandate, Long> {

    Optional<Mandate> findFirstByApplicationIdOrderByIdDesc(Long applicationId);
}
