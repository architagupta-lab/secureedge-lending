package in.secureedge.lending.platform.ai.service;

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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** AI switches (maker-checker), kill switch, human feedback, monitoring (Blueprint 16.1, 16.7, 16.8). */
@Service
@RequiredArgsConstructor
public class AiAdminService {

    private static final Set<String> SCOPES = Set.of("GLOBAL", "PRODUCT", "BRANCH", "CHANNEL");

    private final JdbcTemplate jdbc;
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
            m.put("switches", jdbc.queryForList("""
                    select scope_type, scope_id, mode, confidence_threshold, provider, model_version, prompt_version, daily_cost_limit,
                           allowed_hours, languages, fallback_action, effective_from from cfg_ai_feature where feature_code = ?
                    order by scope_type, scope_id, effective_from desc""", f.name()));
            m.put("suspendedReason", jdbc.query("select reason from ai_feature_suspension where feature_code = ? and cleared_at is null",
                    rs -> rs.next() ? rs.getString(1) : null, f.name()));
            out.add(m);
        }
        return out;
    }

    @Transactional
    public Map<String, Object> requestChange(AiFeature feature, SwitchChange c, String reason, UserContext user) {
        validate(c);
        Long id = jdbc.queryForObject("""
                insert into cfg_ai_feature_change (feature_code, payload, reason, requested_by, requested_at, status)
                values (?, ?::jsonb, ?, ?, now(), 'REQUESTED') returning id""", Long.class, feature.name(), write(c), reason,
                user.userId());
        audit.record("AI_CONFIG", id, "CHANGE_REQUESTED", null, Map.of("feature", feature.name(), "mode", c.mode().name(),
                "scope", c.scopeType() + ":" + c.scopeId(), "reason", reason));
        return jdbc.queryForMap("select id, feature_code, payload::text as payload, reason, status from cfg_ai_feature_change where id = ?", id);
    }

    /** Checker (not the maker) approves: the switch row is written and any automatic suspension is cleared. */
    @Transactional
    public void approveChange(Long changeId, UserContext user) {
        Map<String, Object> ch = jdbc.queryForList("select * from cfg_ai_feature_change where id = ? and status = 'REQUESTED' for update",
                changeId).stream().findFirst().orElseThrow(() -> new NotFoundException("AI-404", "No pending change"));
        if (Objects.equals(((Number) ch.get("requested_by")).longValue(), user.userId())) {
            throw new AccessDeniedBusinessException("AI-103", "Maker-checker: the requester cannot approve an AI switch change");
        }
        String feature = (String) ch.get("feature_code");
        SwitchChange c = read(ch.get("payload").toString());
        jdbc.update("""
                insert into cfg_ai_feature (feature_code, scope_type, scope_id, mode, confidence_threshold, provider, model_version,
                  prompt_version, daily_cost_limit, allowed_hours, languages, fallback_action, effective_from, created_by)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                on conflict (feature_code, scope_type, scope_id, effective_from) do update set mode = excluded.mode,
                  confidence_threshold = excluded.confidence_threshold, provider = excluded.provider, model_version = excluded.model_version,
                  prompt_version = excluded.prompt_version, daily_cost_limit = excluded.daily_cost_limit, allowed_hours = excluded.allowed_hours,
                  languages = excluded.languages, fallback_action = excluded.fallback_action, created_by = excluded.created_by""",
                feature, c.scopeType(), c.scopeId(), c.mode().name(), threshold(c), provider(c), modelVersion(c),
                c.promptVersion() == null ? "v1" : c.promptVersion(), c.dailyCostLimit(), c.allowedHours(), c.languages(),
                c.fallbackAction(), c.effectiveFrom(), user.userId());
        jdbc.update("update ai_feature_suspension set cleared_at = now(), cleared_by = ? where feature_code = ? and cleared_at is null",
                user.userId(), feature);
        jdbc.update("update cfg_ai_feature_change set status = 'APPROVED', approved_by = ?, approved_at = now() where id = ?",
                user.userId(), changeId);
        audit.record("AI_CONFIG", changeId, "CHANGE_APPROVED", null, Map.of("feature", feature, "mode", c.mode().name(),
                "scope", c.scopeType() + ":" + c.scopeId()));
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> pendingChanges() {
        return jdbc.queryForList("""
                select id, feature_code, payload::text as payload, reason, requested_by, requested_at from cfg_ai_feature_change
                where status = 'REQUESTED' order by id""");
    }

    /** Instant, no maker-checker (incident / vendor outage / regulator instruction) - audited and alerted. */
    @Transactional
    public Map<String, Object> killSwitch(boolean on, String reason, UserContext user) {
        if (reason == null || reason.trim().length() < 10) {
            throw new BusinessException("AI-104", "Give a reason of at least 10 characters");
        }
        jdbc.update("update cfg_ai_global set kill_switch = ?, reason = ?, changed_by = ?, changed_at = now() where id = 1",
                on, reason.trim(), user.userId());
        audit.record("AI_CONFIG", 1L, on ? "KILL_SWITCH_ON" : "KILL_SWITCH_OFF", null, Map.of("reason", reason.trim()));
        notifications.alertOps("AI kill switch " + (on ? "ON" : "OFF"), reason.trim() + " (by " + user.username() + ")");
        return jdbc.queryForMap("select kill_switch, reason, changed_at from cfg_ai_global where id = 1");
    }

    @Transactional
    public void feedback(Long inferenceId, String action, JsonNode corrected, String reason, UserContext user) {
        if (count("select count(*) from ai_inference_log where id = ?", inferenceId) == 0) {
            throw new NotFoundException("AI-404", "Unknown inference");
        }
        if (!"ACCEPTED".equals(action) && (reason == null || reason.isBlank())) {
            throw new BusinessException("AI-105", "Say why the AI result was edited or rejected");
        }
        jdbc.update("""
                insert into ai_feedback (inference_id, user_id, action, corrected_value, reason) values (?, ?, ?, ?::jsonb, ?)
                on conflict (inference_id, user_id) do update set action = excluded.action, corrected_value = excluded.corrected_value,
                  reason = excluded.reason, at = now()""", inferenceId, user.userId(), action,
                corrected == null ? null : corrected.toString(), reason);
    }

    /** Per feature, last 30 days: calls by status, acceptance from human feedback, latency, cost today. */
    @Transactional(readOnly = true)
    public Map<String, Object> monitoring() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("killSwitch", jdbc.queryForMap("select kill_switch, reason, changed_at from cfg_ai_global where id = 1"));
        m.put("features", jdbc.queryForList("""
                select l.feature_code, count(*) as calls,
                       count(*) filter (where l.applied) as applied,
                       count(*) filter (where l.status = 'SHADOW') as shadow,
                       count(*) filter (where l.status = 'ERROR') as errors,
                       count(*) filter (where l.status = 'BLOCKED_INPUT') as blocked_inputs,
                       round(avg(l.latency_ms)) as avg_latency_ms,
                       coalesce(sum(l.cost) filter (where l.at >= date_trunc('day', now())), 0) as cost_today,
                       count(f.id) as feedback,
                       count(f.id) filter (where f.action = 'ACCEPTED') as accepted
                from ai_inference_log l left join ai_feedback f on f.inference_id = l.id
                where l.at >= now() - interval '30 days' group by l.feature_code order by l.feature_code"""));
        m.put("models", jdbc.queryForList("""
                select model_code, version, type, owner, validation_report_ref, approved_by, status
                from ai_model_registry order by 1, 2"""));
        return m;
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> inferences(String entityType, Long entityId) {
        return jdbc.queryForList("""
                select id, feature_code, mode, status, confidence, reasons::text as reasons, output::text as output, model_version,
                       prompt_version, applied, at from ai_inference_log where entity_type = ? and entity_id = ? order by id desc limit 50""",
                entityType, entityId);
    }

    // ------------------------------------------------------------------ validation

    private void validate(SwitchChange c) {
        if (c.mode() == null || c.scopeType() == null || !SCOPES.contains(c.scopeType()) || c.effectiveFrom() == null) {
            throw new BusinessException("AI-101", "mode, scopeType (GLOBAL/PRODUCT/BRANCH/CHANNEL) and effectiveFrom are required");
        }
        if ("GLOBAL".equals(c.scopeType()) != "*".equals(c.scopeId())) {
            throw new BusinessException("AI-101", "GLOBAL scope uses scopeId '*'; other scopes need a product code, branch id or channel");
        }
        if ("BRANCH".equals(c.scopeType()) && count("select count(*) from mst_branch where id::text = ?", c.scopeId()) == 0) {
            throw new BusinessException("AI-101", "Unknown branch id " + c.scopeId());
        }
        if ("PRODUCT".equals(c.scopeType()) && count("select count(*) from cfg_loan_product where code = ?", c.scopeId()) == 0) {
            throw new BusinessException("AI-101", "Unknown product " + c.scopeId());
        }
        BigDecimal t = threshold(c);
        if (t.signum() < 0 || t.compareTo(BigDecimal.ONE) > 0) {
            throw new BusinessException("AI-101", "confidenceThreshold must be between 0 and 1");
        }
        if (c.allowedHours() != null && !c.allowedHours().matches("^([01][0-9]|2[0-3]):[0-5][0-9]-([01][0-9]|2[0-3]):[0-5][0-9]$")) {
            throw new BusinessException("AI-101", "allowedHours must look like 08:00-19:00");
        }
        if (c.mode() != AiMode.OFF && count("""
                select count(*) from ai_model_registry where model_code = ? and version = ? and status = 'APPROVED'""",
                provider(c), modelVersion(c)) == 0) {
            throw new BusinessException("AI-102", "Model " + provider(c) + "/" + modelVersion(c) + " is not APPROVED in the model registry");
        }
    }

    /** count(*) never returns null; the explicit default keeps the null-analysis honest. */
    private long count(String sql, Object... args) {
        Long n = jdbc.queryForObject(sql, Long.class, args);
        return n == null ? 0 : n;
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
