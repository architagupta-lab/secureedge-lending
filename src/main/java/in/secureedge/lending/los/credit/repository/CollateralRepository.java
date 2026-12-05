package in.secureedge.lending.los.credit.repository;

import in.secureedge.lending.los.credit.model.Collateral;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CollateralRepository extends JpaRepository<Collateral, Long> {
    List<Collateral> findByApplicationIdOrderByIdAsc(Long applicationId);
}
