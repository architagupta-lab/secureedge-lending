package in.secureedge.lending.platform.audit.service;

import in.secureedge.lending.platform.audit.api.AuditEntryDto;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Component;

/** Read side for the audit controller (keeps AuditService package-private). */
@Component
@RequiredArgsConstructor
public class AuditQueryFacade {

    private final AuditService service;

    public Page<AuditEntryDto> search(String entityType, Long entityId, Pageable pageable) {
        return service.search(entityType, entityId, pageable);
    }
}
