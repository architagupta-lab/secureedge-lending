package in.secureedge.lending.los.underwriting.repository;

import in.secureedge.lending.los.underwriting.model.Deviation;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DeviationRepository extends JpaRepository<Deviation, Long> {

    List<Deviation> findByApplicationIdOrderByIdAsc(Long applicationId);
}
