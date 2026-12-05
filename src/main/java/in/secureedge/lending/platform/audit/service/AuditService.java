package in.secureedge.lending.platform.audit.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import in.secureedge.lending.platform.audit.api.AuditApi;
import in.secureedge.lending.platform.audit.api.AuditEntryDto;
import in.secureedge.lending.platform.audit.model.AuditLog;
import in.secureedge.lending.platform.audit.repository.AuditLogRepository;
import in.secureedge.lending.platform.audit.model.LoginLog;
import in.secureedge.lending.platform.audit.repository.LoginLogRepository;
import in.secureedge.lending.platform.common.security.CurrentUser;
import in.secureedge.lending.platform.common.security.UserContext;
import in.secureedge.lending.platform.common.filter.TraceIdFilter;
import java.time.Instant;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.slf4j.MDC;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Writes audit rows. Values passed in must already be safe to store: callers pass DTOs that hold
 * masked PII, never raw PAN / Aadhaar / account numbers.
 */
@Service
@RequiredArgsConstructor
class AuditService implements AuditApi {

    private static final int MAX_DEVICE_LEN = 250;

    private final AuditLogRepository auditLogs;
    private final LoginLogRepository loginLogs;
    private final ObjectMapper objectMapper;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void record(String entityType, Long entityId, String action, Object oldValue, Object newValue) {
        Optional<UserContext> user = CurrentUser.optional();
        auditLogs.save(AuditLog.builder()
                .entityType(entityType)
                .entityId(entityId)
                .action(action)
                .oldValue(toJson(oldValue))
                .newValue(toJson(newValue))
                .userId(user.map(UserContext::userId).orElse(null))
                .username(user.map(UserContext::username).orElse("SYSTEM"))
                .ip(CurrentUser.clientIp().orElse(null))
                .device(truncate(CurrentUser.userAgent().orElse(null)))
                .traceId(MDC.get(TraceIdFilter.MDC_KEY))
                .at(Instant.now())
                .build());
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordSecurityEvent(String entityType, Long entityId, String action, Object detail) {
        Optional<UserContext> user = CurrentUser.optional();
        auditLogs.save(AuditLog.builder()
                .entityType(entityType)
                .entityId(entityId)
                .action(action)
                .newValue(toJson(detail))
                .userId(user.map(UserContext::userId).orElse(null))
                .username(user.map(UserContext::username).orElse("SYSTEM"))
                .ip(CurrentUser.clientIp().orElse(null))
                .device(truncate(CurrentUser.userAgent().orElse(null)))
                .traceId(MDC.get(TraceIdFilter.MDC_KEY))
                .at(Instant.now())
                .build());
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordLogin(Long userId, String username, LoginEvent event, String detail) {
        loginLogs.save(LoginLog.builder()
                .userId(userId)
                .username(username)
                .event(event.name())
                .detail(detail)
                .ip(CurrentUser.clientIp().orElse(null))
                .device(truncate(CurrentUser.userAgent().orElse(null)))
                .at(Instant.now())
                .build());
    }

    @Transactional(readOnly = true)
    public Page<AuditEntryDto> search(String entityType, Long entityId, Pageable pageable) {
        Page<AuditLog> page = entityId == null
                ? auditLogs.findByEntityTypeOrderByAtDesc(entityType, pageable)
                : auditLogs.findByEntityTypeAndEntityIdOrderByAtDesc(entityType, entityId, pageable);
        return page.map(a -> new AuditEntryDto(a.getId(), a.getEntityType(), a.getEntityId(), a.getAction(),
                a.getOldValue(), a.getNewValue(), a.getUserId(), a.getUsername(), a.getIp(), a.getTraceId(), a.getAt()));
    }

    private String toJson(Object value) {
        if (value == null) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Audit value is not serialisable: " + value.getClass(), e);
        }
    }

    private static String truncate(String s) {
        return s == null || s.length() <= MAX_DEVICE_LEN ? s : s.substring(0, MAX_DEVICE_LEN);
    }
}
