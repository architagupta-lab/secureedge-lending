package in.secureedge.lending.los.documentation.repository;

import in.secureedge.lending.los.documentation.model.EsignRequest;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface EsignRequestRepository extends JpaRepository<EsignRequest, Long> {

    Optional<EsignRequest> findByTxnId(String txnId);

    Optional<EsignRequest> findFirstByApplicationIdOrderByIdDesc(Long applicationId);
}
