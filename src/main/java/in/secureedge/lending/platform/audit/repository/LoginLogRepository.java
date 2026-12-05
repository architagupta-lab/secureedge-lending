package in.secureedge.lending.platform.audit.repository;

import in.secureedge.lending.platform.audit.model.LoginLog;

import org.springframework.data.jpa.repository.JpaRepository;

public interface LoginLogRepository extends JpaRepository<LoginLog, Long> {
}
