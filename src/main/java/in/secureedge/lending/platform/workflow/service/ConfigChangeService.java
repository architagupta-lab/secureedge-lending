package in.secureedge.lending.platform.workflow.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import in.secureedge.lending.platform.audit.api.AuditApi;
import in.secureedge.lending.platform.common.exception.AccessDeniedBusinessException;
import in.secureedge.lending.platform.common.exception.BusinessException;
import in.secureedge.lending.platform.common.exception.NotFoundException;
import in.secureedge.lending.platform.common.security.UserContext;
import in.secureedge.lending.platform.workflow.api.ConfigChangeAction;
import in.secureedge.lending.platform.workflow.api.ConfigChangeApi;
import in.secureedge.lending.platform.workflow.api.ConfigChangeDto;
import in.secureedge.lending.platform.workflow.api.ConfigChangeHandler;
import in.secureedge.lending.platform.workflow.repository.ConfigChangeJdbcRepository;
import in.secureedge.lending.platform.workflow.repository.ConfigChangeJdbcRepository.Row;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Maker-checker for admin configuration (Blueprint 9.1, 12.2). The maker's request is stored as PENDING and validated by the
 * owning module's {@link ConfigChangeHandler}; a different admin approves it, which applies it, or rejects it. The requester
 * can withdraw their own request (CANCELLED). Handlers are looked up per call because they call back into this service to
 * request changes.
 */
@Service
@RequiredArgsConstructor
public class ConfigChangeService implements ConfigChangeApi {

    private static final String AUDIT = "CFG_CHANGE_REQUEST";
    private static final Set<String> STATUSES = Set.of("PENDING", "APPROVED", "REJECTED", "CANCELLED");
    private static final int MIN_TEXT = 5;
    private static final int MAX_TEXT = 300;

    private final ConfigChangeJdbcRepository requests;
    private final ObjectProvider<ConfigChangeHandler> handlers;
    private final AuditApi audit;
    private final ObjectMapper json;
    private final Clock clock;

    @Override
    @Transactional
    public ConfigChangeDto request(String configType, String configKey, ConfigChangeAction action, JsonNode payload, String reason,
            UserContext maker) {
        String why = requireText(reason, "CFG-105", "Give a reason of " + MIN_TEXT + " to " + MAX_TEXT + " characters");
        handler(configType).validate(action, configKey, payload);
        Long id;
        try {
            id = requests.insert(configType, configKey, action.name(), payload.toString(), why, maker.userId(), now());
        } catch (DuplicateKeyException e) {
            throw new BusinessException("CFG-102", "A change to " + configKey + " is already waiting for approval", HttpStatus.CONFLICT);
        }
        audit.record(AUDIT, id, "REQUESTED", null,
                Map.of("configType", configType, "configKey", configKey, "action", action.name(), "reason", why));
        return toDto(requests.find(id).orElseThrow());
    }

    /** The checker (not the maker) approves: the owning module applies the change. */
    @Transactional
    public ConfigChangeDto approve(Long id, String remarks, UserContext checker) {
        Row row = requirePending(id);
        if (Objects.equals(row.requestedBy(), checker.userId())) {
            throw new AccessDeniedBusinessException("CFG-103", "Maker-checker: the requester cannot approve their own change");
        }
        ConfigChangeAction action = ConfigChangeAction.valueOf(row.action());
        JsonNode payload = parse(row.payload());
        ConfigChangeHandler handler = handler(row.configType());
        handler.validate(action, row.configKey(), payload);
        handler.apply(action, row.configKey(), payload);
        requests.markDecided(id, "APPROVED", checker.userId(), now(), optionalText(remarks));
        audit.record(AUDIT, id, "APPROVED", Map.of("status", "PENDING"),
                Map.of("status", "APPROVED", "configType", row.configType(), "configKey", row.configKey(), "action", row.action()));
        return toDto(requests.find(id).orElseThrow());
    }

    /** A checker rejects; if the requester themselves decides, it is a withdrawal (CANCELLED). Remarks are required. */
    @Transactional
    public ConfigChangeDto reject(Long id, String remarks, UserContext user) {
        String why = requireText(remarks, "CFG-106", "Give remarks of " + MIN_TEXT + " to " + MAX_TEXT + " characters");
        Row row = requirePending(id);
        String status = Objects.equals(row.requestedBy(), user.userId()) ? "CANCELLED" : "REJECTED";
        requests.markDecided(id, status, user.userId(), now(), why);
        audit.record(AUDIT, id, status, Map.of("status", "PENDING"),
                Map.of("status", status, "configType", row.configType(), "configKey", row.configKey(), "remarks", why));
        return toDto(requests.find(id).orElseThrow());
    }

    @Transactional(readOnly = true)
    public List<ConfigChangeDto> list(String status, String configType) {
        if (status != null && !STATUSES.contains(status)) {
            throw new BusinessException("CFG-107", "status must be one of " + STATUSES);
        }
        return requests.findAll(status, configType).stream().map(this::toDto).toList();
    }

    @Transactional(readOnly = true)
    public ConfigChangeDto get(Long id) {
        return requests.find(id).map(this::toDto).orElseThrow(() -> new NotFoundException("CFG-404", "Change request not found"));
    }

    private Row requirePending(Long id) {
        Row row = requests.lock(id).orElseThrow(() -> new NotFoundException("CFG-404", "Change request not found"));
        if (!"PENDING".equals(row.status())) {
            throw new BusinessException("CFG-104", "This change is already " + row.status(), HttpStatus.CONFLICT);
        }
        return row;
    }

    private ConfigChangeHandler handler(String configType) {
        return handlers.orderedStream().filter(h -> h.configType().equals(configType)).findFirst()
                .orElseThrow(() -> new BusinessException("CFG-101", "Unknown configuration type " + configType));
    }

    private ConfigChangeDto toDto(Row r) {
        return new ConfigChangeDto(r.id(), r.configType(), r.configKey(), ConfigChangeAction.valueOf(r.action()), parse(r.payload()),
                r.reason(), r.status(), r.requestedBy(), r.requestedByName(), r.requestedAt().toInstant(), r.decidedBy(),
                r.decidedByName(), r.decidedAt() == null ? null : r.decidedAt().toInstant(), r.decisionRemarks());
    }

    /** Decimal numbers stay exact (a rate of 0.1 must not come back as a double). */
    private JsonNode parse(String text) {
        try {
            return json.readerFor(JsonNode.class).with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).readTree(text);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Stored change payload is not valid JSON", e);
        }
    }

    private Timestamp now() {
        return Timestamp.from(clock.instant());
    }

    private static String requireText(String text, String code, String message) {
        String t = text == null ? "" : text.trim();
        if (t.length() < MIN_TEXT || t.length() > MAX_TEXT) {
            throw new BusinessException(code, message);
        }
        return t;
    }

    private static String optionalText(String text) {
        return text == null || text.isBlank() ? null : text.trim();
    }
}
