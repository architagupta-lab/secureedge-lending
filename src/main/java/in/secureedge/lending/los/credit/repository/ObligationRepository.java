package in.secureedge.lending.los.credit.repository;

import in.secureedge.lending.los.credit.model.ExistingObligation;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ObligationRepository extends JpaRepository<ExistingObligation, Long> {
    List<ExistingObligation> findByApplicationIdOrderByIdAsc(Long applicationId);

    void deleteByApplicationIdAndApplicantIdAndSource(Long applicationId, Long applicantId, String source);
}
