package in.secureedge.lending.los.kyc.repository;

import in.secureedge.lending.los.kyc.model.AadhaarOtpRequest;
import java.time.Instant;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AadhaarOtpRepository extends JpaRepository<AadhaarOtpRequest, Long> {

    List<AadhaarOtpRequest> findByApplicantIdAndStatus(Long applicantId, String status);

    long countByApplicantIdAndCreatedAtAfter(Long applicantId, Instant since);
}
