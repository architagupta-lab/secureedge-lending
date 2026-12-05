package in.secureedge.lending.platform.masters.repository;

import in.secureedge.lending.platform.masters.model.ReasonCode;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ReasonCodeRepository extends JpaRepository<ReasonCode, Long> {

    boolean existsByTypeAndCodeAndActiveTrue(String type, String code);

    List<ReasonCode> findByTypeAndActiveTrueOrderBySortOrder(String type);
}
