package in.secureedge.lending.los.underwriting.repository;

import in.secureedge.lending.los.underwriting.model.PolicyResult;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PolicyResultRepository extends JpaRepository<PolicyResult, Long> {

    List<PolicyResult> findByApplicationIdAndRunNoOrderByIdAsc(Long applicationId, int runNo);

    @org.springframework.data.jpa.repository.Query("select coalesce(max(p.runNo), 0) from PolicyResult p where p.applicationId = :applicationId")
    int lastRun(Long applicationId);
}
