package in.secureedge.lending.platform.masters.repository;

import in.secureedge.lending.platform.masters.model.Lookup;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface LookupRepository extends JpaRepository<Lookup, Long> {

    boolean existsByTypeAndCodeAndActiveTrue(String type, String code);

    List<Lookup> findByTypeAndActiveTrueOrderBySortOrder(String type);
}
