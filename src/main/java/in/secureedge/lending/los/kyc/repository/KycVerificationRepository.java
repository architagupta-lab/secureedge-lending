package in.secureedge.lending.los.kyc.repository;

import in.secureedge.lending.los.kyc.model.KycVerification;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface KycVerificationRepository extends JpaRepository<KycVerification, Long> {

    List<KycVerification> findByApplicationIdOrderByIdDesc(Long applicationId);
}
