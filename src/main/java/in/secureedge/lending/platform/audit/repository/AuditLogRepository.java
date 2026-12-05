package in.secureedge.lending.platform.audit.repository;

import in.secureedge.lending.platform.audit.model.AuditLog;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AuditLogRepository extends JpaRepository<AuditLog, Long> {

    Page<AuditLog> findByEntityTypeAndEntityIdOrderByAtDesc(String entityType, Long entityId, Pageable pageable);

    Page<AuditLog> findByEntityTypeOrderByAtDesc(String entityType, Pageable pageable);
}
