package in.secureedge.lending.platform.ai.repository;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/**
 * SQL moved unchanged out of AiAdminService, AiGatewayService, AiSwitchResolver: same statements, same parameters, same results.
 */
@Repository
@RequiredArgsConstructor
public class AiJdbcRepository {

    private final JdbcTemplate jdbc;

    public List<Map<String, Object>> findFeatureSettings(String name) {
        return jdbc.queryForList("""
                    select scope_type, scope_id, mode, confidence_threshold, provider, model_version, prompt_version, daily_cost_limit,
                           allowed_hours, languages, fallback_action, effective_from from cfg_ai_feature where feature_code = ?
                    order by scope_type, scope_id, effective_from desc""", name);
    }

    public String findActiveSuspensionReason(String name) {
        return jdbc.query("select reason from ai_feature_suspension where feature_code = ? and cleared_at is null", rs -> rs.next() ? rs.getString(1) : null,
                name);
    }

    public Long insertFeatureChange(String name, String payload, String reason, Long userId) {
        return jdbc.queryForObject("""
                insert into cfg_ai_feature_change (feature_code, payload, reason, requested_by, requested_at, status)
                values (?, ?::jsonb, ?, ?, now(), 'REQUESTED') returning id""", Long.class, name, payload, reason, userId);
    }

    public Map<String, Object> getFeatureChange(Long id) {
        return jdbc.queryForMap("select id, feature_code, payload::text as payload, reason, status from cfg_ai_feature_change where id = ?", id);
    }

    public List<Map<String, Object>> lockPendingFeatureChange(Long changeId) {
        return jdbc.queryForList("select * from cfg_ai_feature_change where id = ? and status = 'REQUESTED' for update", changeId);
    }

    public int upsertFeatureSetting(String feature, String scopeType, String scopeId, String mode, BigDecimal confidenceThreshold, String provider,
            String modelVersion, String promptVersion, BigDecimal dailyCostLimit, String allowedHours, String languages, String fallbackAction,
            LocalDate effectiveFrom, Long userId) {
        return jdbc.update("""
                insert into cfg_ai_feature (feature_code, scope_type, scope_id, mode, confidence_threshold, provider, model_version,
                  prompt_version, daily_cost_limit, allowed_hours, languages, fallback_action, effective_from, created_by)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                on conflict (feature_code, scope_type, scope_id, effective_from) do update set mode = excluded.mode,
                  confidence_threshold = excluded.confidence_threshold, provider = excluded.provider, model_version = excluded.model_version,
                  prompt_version = excluded.prompt_version, daily_cost_limit = excluded.daily_cost_limit, allowed_hours = excluded.allowed_hours,
                  languages = excluded.languages, fallback_action = excluded.fallback_action, created_by = excluded.created_by""", feature, scopeType,
                          scopeId, mode, confidenceThreshold, provider, modelVersion, promptVersion, dailyCostLimit, allowedHours, languages, fallbackAction,
                          effectiveFrom, userId);
    }

    public int clearSuspension(Long userId, String feature) {
        return jdbc.update("update ai_feature_suspension set cleared_at = now(), cleared_by = ? where feature_code = ? and cleared_at is null", userId,
                feature);
    }

    public int markFeatureChangeApproved(Long userId, Long changeId) {
        return jdbc.update("update cfg_ai_feature_change set status = 'APPROVED', approved_by = ?, approved_at = now() where id = ?", userId, changeId);
    }

    public List<Map<String, Object>> findPendingFeatureChanges() {
        return jdbc.queryForList("""
                select id, feature_code, payload::text as payload, reason, requested_by, requested_at from cfg_ai_feature_change
                where status = 'REQUESTED' order by id""");
    }

    public int updateKillSwitch(boolean on, String trim, Long userId) {
        return jdbc.update("update cfg_ai_global set kill_switch = ?, reason = ?, changed_by = ?, changed_at = now() where id = 1", on, trim, userId);
    }

    public Map<String, Object> getKillSwitchState() {
        return jdbc.queryForMap("select kill_switch, reason, changed_at from cfg_ai_global where id = 1");
    }

    public int upsertFeedback(Long inferenceId, Long userId, String action, String correctedValue, String reason) {
        return jdbc.update("""
                insert into ai_feedback (inference_id, user_id, action, corrected_value, reason) values (?, ?, ?, ?::jsonb, ?)
                on conflict (inference_id, user_id) do update set action = excluded.action, corrected_value = excluded.corrected_value,
                  reason = excluded.reason, at = now()""", inferenceId, userId, action, correctedValue, reason);
    }

    public List<Map<String, Object>> findUsageSummary() {
        return jdbc.queryForList("""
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
                where l.at >= now() - interval '30 days' group by l.feature_code order by l.feature_code""");
    }

    public List<Map<String, Object>> findModels() {
        return jdbc.queryForList("""
                select model_code, version, type, owner, validation_report_ref, approved_by, status
                from ai_model_registry order by 1, 2""");
    }

    public List<Map<String, Object>> findInferencesForEntity(String entityType, Long entityId) {
        return jdbc.queryForList("""
                select id, feature_code, mode, status, confidence, reasons::text as reasons, output::text as output, model_version,
                       prompt_version, applied, at from ai_inference_log where entity_type = ? and entity_id = ? order by id desc limit 50""", entityType,
                               entityId);
    }

    public Long insertInferenceLog(String name, String entityType, Long entityId, String name2, String name3, String provider, String inputRef,
            String inputMasked, String output, BigDecimal confidence, String reasons, int ms, BigDecimal cost, String modelVersion, String promptVersion,
            boolean applied, Timestamp at) {
        return jdbc.queryForObject("""
                insert into ai_inference_log (feature_code, entity_type, entity_id, mode, status, provider, input_ref, input_masked,
                  output, confidence, reasons, latency_ms, cost, model_version, prompt_version, applied, at)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?::jsonb, ?, ?, ?, ?, ?, ?) returning id""", Long.class, name, entityType, entityId, name2,
                        name3, provider, inputRef, inputMasked, output, confidence, reasons, ms, cost, modelVersion, promptVersion, applied, at);
    }

    public Boolean isKillSwitchOn() {
        return jdbc.queryForObject("select kill_switch from cfg_ai_global where id = 1", Boolean.class);
    }

    public Long countApprovedModelVersions(String provider, String version) {
        return jdbc.queryForObject("select count(*) from ai_model_registry where model_code = ? and version = ? and status = 'APPROVED'", Long.class,
                provider, version);
    }

    public BigDecimal sumCostToday(String name, LocalDate date) {
        return jdbc.queryForObject("""
                select coalesce(sum(cost), 0) from ai_inference_log where feature_code = ?
                and (at at time zone 'Asia/Kolkata')::date = ?""", BigDecimal.class, name, date);
    }

    public List<String> findRecentStatuses(String name, int errorWindow) {
        return jdbc.queryForList("""
                select status from ai_inference_log where feature_code = ? and status not in ('OFF','KILLED')
                order by id desc limit ?""", String.class, name, errorWindow);
    }

    public int insertFeatureSuspension(String name, String reason, String name2) {
        return jdbc.update("""
                insert into ai_feature_suspension (feature_code, reason, suspended_at) select ?, ?, now()
                where not exists (select 1 from ai_feature_suspension where feature_code = ? and cleared_at is null)""", name, reason, name2);
    }

    public <T> List<T> findEffectiveSwitches(RowMapper<T> rowMapper, String name, LocalDate effectiveFrom) {
        return jdbc.query("""
                select distinct on (scope_type, scope_id) id, scope_type, scope_id, mode, confidence_threshold, provider,
                       model_version, prompt_version, daily_cost_limit, allowed_hours, languages, fallback_action, effective_from
                from cfg_ai_feature where feature_code = ? and effective_from <= ?
                order by scope_type, scope_id, effective_from desc, id desc""", rowMapper, name, effectiveFrom);
    }

    // count(*) never returns null; the explicit default keeps the null-analysis honest (as the service helper did).

    public long countInferenceLogsById(Long inferenceId) {
        Long n = jdbc.queryForObject("select count(*) from ai_inference_log where id = ?", Long.class, inferenceId);
        return n == null ? 0 : n;
    }

    public long countBranchesById(String branchId) {
        Long n = jdbc.queryForObject("select count(*) from mst_branch where id::text = ?", Long.class, branchId);
        return n == null ? 0 : n;
    }

    public long countProductsByCode(String productCode) {
        Long n = jdbc.queryForObject("select count(*) from cfg_loan_product where code = ?", Long.class, productCode);
        return n == null ? 0 : n;
    }

    public long countApprovedModels(String modelCode, String version) {
        Long n = jdbc.queryForObject("""
                select count(*) from ai_model_registry where model_code = ? and version = ? and status = 'APPROVED'""",
                Long.class, modelCode, version);
        return n == null ? 0 : n;
    }
}
