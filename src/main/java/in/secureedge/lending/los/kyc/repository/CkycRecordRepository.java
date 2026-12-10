package in.secureedge.lending.los.kyc.repository;

import in.secureedge.lending.los.kyc.model.CkycRecord;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CkycRecordRepository extends JpaRepository<CkycRecord, Long> {

    /** The applicant's latest hit (any status). */
    Optional<CkycRecord> findFirstByApplicationIdAndApplicantIdOrderByIdDesc(Long applicationId, Long applicantId);

    List<CkycRecord> findByApplicantIdAndStatusIn(Long applicantId, Collection<CkycRecord.Status> statuses);

    List<CkycRecord> findByApplicationIdOrderByIdDesc(Long applicationId);
}
