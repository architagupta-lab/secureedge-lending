package in.secureedge.lending.los.documentation.repository;

import in.secureedge.lending.los.documentation.model.Kfs;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface KfsRepository extends JpaRepository<Kfs, Long> {

    Optional<Kfs> findFirstByApplicationIdOrderByIdDesc(Long applicationId);

    java.util.List<Kfs> findByApplicationId(Long applicationId);
}
