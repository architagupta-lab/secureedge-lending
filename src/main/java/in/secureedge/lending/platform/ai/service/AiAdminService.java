package in.secureedge.lending.platform.ai.service;

import in.secureedge.lending.platform.ai.repository.AiJdbcRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import in.secureedge.lending.platform.ai.api.AiFeature;
import in.secureedge.lending.platform.ai.api.AiMode;
import in.secureedge.lending.platform.audit.api.AuditApi;
import in.secureedge.lending.platform.common.security.UserContext;
import in.secureedge.lending.platform.common.exception.AccessDeniedBusinessException;
import in.secureedge.lending.platform.common.exception.BusinessException;
import in.secureedge.lending.platform.common.exception.NotFoundException;
import in.secureedge.lending.platform.notification.api.NotificationApi;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** AI switches (maker-checker), kill switch, human feedback, monitoring (Blueprint 16.1, 16.7, 16.8). */
@Service
@RequiredArgsConstructor
public class AiAdminService {

    private static final Set<String> SCOPES = Set.of("GLOBAL", "PRODUCT", "BRANCH", "CHANNEL");

    private final AiJdbcRepository aiJdbcRepository;
    private final ObjectMapper json;
    private final AuditApi audit;
    private final NotificationApi notifications;

    public record SwitchChange(String scopeType, String scopeId, AiMode mode, BigDecimal confidenceThreshold, String provider,
            String modelVersion, String promptVersion, BigDecimal dailyCostLimit, String allowedHours, String languages,
            String fallbackAction, LocalDate effectiveFrom) {
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> features() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (AiFeature f : AiFeature.values()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("code", f.name());
            m.put("recommendedMode", f.recommendedMode());
            m.put("customerFacing", f.customerFacing());
            m.put("switches", aiJdbcRepository.findFeatureSettings(f.name()));
            m.put("suspendedReason", aiJdbcRepository.findActiveSuspensionReason(f.name()));
            out.add(m);
        }
        return out;
    }

    @Transactional
    public Map<String, Object> requestChange(AiFeature feature, SwitchChange c, String reason, UserContext user) {
        validate(c);
        Long id = aiJdbcRepository.insertFeatureChange(feature.name(), write(c), reason, user.userId());
        audit.record("AI_CONFIG", id, "CHANGE_REQUESTED", null, Map.of("feature", feature.name(), "mode", c.mode().name(),
                "scope", c.scopeType() + ":" + c.scopeId(), "reason", reason));
        return aiJdbcRepository.getFeatureChange(id);
    }

    /** Checker (not the maker) approves: the switch row is written and any automatic suspension is cleared. */
    @Transactional
    public void approveChange(Long changeId, UserContext user) {
        Map<String,
                Object> ch = aiJdbcRepository.lockPendingFeatureChange(changeId).stream().findFirst().orElseThrow(() -> new NotFoundException("AI-404",
                        "No pending change"));
        if (Objects.equals(((Number) ch.get("requested_by")).longValue(), user.userId())) {
            throw new AccessDeniedBusinessException("AI-103", "Maker-checker: the requester cannot approve an AI switch change");
        }
        String feature = (String) ch.get("feature_code");
        SwitchChange c = read(ch.get("payload").toString());
        aiJdbcRepository.upsertFeatureSetting(feature, c.scopeType(), c.scopeId(), c.mode().name(), threshold(c), provider(c), modelVersion(c),
                c.promptVersion() == null ? "v1" : c.promptVersion(), c.dailyCostLimit(), c.allowedHours(), c.languages(), c.fallbackAction(),
                c.effectiveFrom(), user.userId());
        aiJdbcRepository.clearSuspension(user.userId(), feature);
        aiJdbcRepository.markFeatureChangeApproved(user.userId(), changeId);
        audit.record("AI_CONFIG", changeId, "CHANGE_APPROVED", null, Map.of("feature", feature, "mode", c.mode().name(),
                "scope", c.scopeType() + ":" + c.scopeId()));
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> pendingChanges() {
        return aiJdbcRepository.findPendingFeatureChanges();
    }

    /** Instant, no maker-checker (incident / vendor outage / regulator instruction) - audited and alerted. */
    @Transactional
    public Map<String, Object> killSwitch(boolean on, String reason, UserContext user) {
        if (reason == null || reason.trim().length() < 10) {
            throw new BusinessException("AI-104", "Give a reason of at least 10 characters");
        }
        aiJdbcRepository.updateKillSwitch(on, reason.trim(), user.userId());
        audit.record("AI_CONFIG", 1L, on ? "KILL_SWITCH_ON" : "KILL_SWITCH_OFF", null, Map.of("reason", reason.trim()));
        notifications.alertOps("AI kill switch " + (on ? "ON" : "OFF"), reason.trim() + " (by " + user.username() + ")");
        return aiJdbcRepository.getKillSwitchState();
    }

    @Transactional
    public void feedback(Long inferenceId, String action, JsonNode corrected, String reason, UserContext user) {
        if (aiJdbcRepository.countInferenceLogsById(inferenceId) == 0) {
            throw new NotFoundException("AI-404", "Unknown inference");
        }
        if (!"ACCEPTED".equals(action) && (reason == null || reason.isBlank())) {
            throw new BusinessException("AI-105", "Say why the AI result was edited or rejected");
        }
        aiJdbcRepository.upsertFeedback(inferenceId, user.userId(), action, corrected == null ? null : corrected.toString(), reason);
    }

    /** Per feature, last 30 days: calls by status, acceptance from human feedback, latency, cost today. */
    @Transactional(readOnly = true)
    public Map<String, Object> monitoring() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("killSwitch", aiJdbcRepository.getKillSwitchState());
        m.put("features", aiJdbcRepository.findUsageSummary());
        m.put("models", aiJdbcRepository.findModels());
        return m;
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> inferences(String entityType, Long entityId) {
        return aiJdbcRepository.findInferencesForEntity(entityType, entityId);
    }

    // ------------------------------------------------------------------ validation

    private void validate(SwitchChange c) {
        if (c.mode() == null || c.scopeType() == null || !SCOPES.contains(c.scopeType()) || c.effectiveFrom() == null) {
            throw new BusinessException("AI-101", "mode, scopeType (GLOBAL/PRODUCT/BRANCH/CHANNEL) and effectiveFrom are required");
        }
        if ("GLOBAL".equals(c.scopeType()) != "*".equals(c.scopeId())) {
            throw new BusinessException("AI-101", "GLOBAL scope uses scopeId '*'; other scopes need a product code, branch id or channel");
        }
        if ("BRANCH".equals(c.scopeType()) && aiJdbcRepository.countBranchesById(c.scopeId()) == 0) {
            throw new BusinessException("AI-101", "Unknown branch id " + c.scopeId());
        }
        if ("PRODUCT".equals(c.scopeType()) && aiJdbcRepository.countProductsByCode(c.scopeId()) == 0) {
            throw new BusinessException("AI-101", "Unknown product " + c.scopeId());
        }
        BigDecimal t = threshold(c);
        if (t.signum() < 0 || t.compareTo(BigDecimal.ONE) > 0) {
            throw new BusinessException("AI-101", "confidenceThreshold must be between 0 and 1");
        }
        if (c.allowedHours() != null && !c.allowedHours().matches("^([01][0-9]|2[0-3]):[0-5][0-9]-([01][0-9]|2[0-3]):[0-5][0-9]$")) {
            throw new BusinessException("AI-101", "allowedHours must look like 08:00-19:00");
        }
        if (c.mode() != AiMode.OFF && aiJdbcRepository.countApprovedModels(provider(c), modelVersion(c)) == 0) {
            throw new BusinessException("AI-102", "Model " + provider(c) + "/" + modelVersion(c) + " is not APPROVED in the model registry");
        }
    }


    private static BigDecimal threshold(SwitchChange c) {
        return c.confidenceThreshold() == null ? new BigDecimal("0.90") : c.confidenceThreshold();
    }

    private static String provider(SwitchChange c) {
        return c.provider() == null ? "RULES" : c.provider();
    }

    private static String modelVersion(SwitchChange c) {
        return c.modelVersion() == null ? "rules-1" : c.modelVersion();
    }

    private String write(Object o) {
        try {
            return json.writeValueAsString(o);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private SwitchChange read(String s) {
        try {
            return json.readValue(s, SwitchChange.class);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
