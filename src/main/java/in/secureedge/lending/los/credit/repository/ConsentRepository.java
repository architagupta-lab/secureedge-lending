package in.secureedge.lending.los.credit.repository;

import in.secureedge.lending.los.credit.model.Consent;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ConsentRepository extends JpaRepository<Consent, Long> {
    List<Consent> findByApplicationIdOrderByIdDesc(Long applicationId);

    boolean existsByApplicationIdAndApplicantIdAndPurpose(Long applicationId, Long applicantId, String purpose);
}
