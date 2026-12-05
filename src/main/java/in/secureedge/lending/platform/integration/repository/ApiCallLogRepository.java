package in.secureedge.lending.platform.integration.repository;

import in.secureedge.lending.platform.integration.model.ApiCallLog;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ApiCallLogRepository extends JpaRepository<ApiCallLog, Long> {
}
