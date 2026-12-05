package in.secureedge.lending.los.kyc.repository;

import in.secureedge.lending.los.kyc.model.KycRequirement;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface KycRequirementRepository extends JpaRepository<KycRequirement, Long> {

    List<KycRequirement> findByProductCodeAndActiveTrue(String productCode);

    List<KycRequirement> findByProductCodeIsNullAndActiveTrue();
}
