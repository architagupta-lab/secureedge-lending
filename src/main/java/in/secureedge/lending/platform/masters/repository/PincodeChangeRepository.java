package in.secureedge.lending.platform.masters.repository;

import in.secureedge.lending.platform.masters.model.PincodeChange;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PincodeChangeRepository extends JpaRepository<PincodeChange, Long> {

    boolean existsByPincodeAndStatus(String pincode, PincodeChange.Status status);

    List<PincodeChange> findByStatusOrderByIdAsc(PincodeChange.Status status);

    List<PincodeChange> findByPincodeOrderByIdDesc(String pincode);
}
