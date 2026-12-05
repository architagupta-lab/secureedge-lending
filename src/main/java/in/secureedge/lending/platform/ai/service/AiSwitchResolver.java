package in.secureedge.lending.platform.ai.service;

import in.secureedge.lending.platform.ai.api.AiContext;
import in.secureedge.lending.platform.ai.api.AiFeature;
import in.secureedge.lending.platform.batch.api.BusinessDateService;
import in.secureedge.lending.platform.masters.api.MastersApi;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Blueprint 16.1 switch levels, most specific wins: CHANNEL > BRANCH (the closest branch / region covering the
 * context's branch) > PRODUCT > GLOBAL. Per scope, the latest row effective on the business date. No row = OFF.
 */
@Component
@RequiredArgsConstructor
class AiSwitchResolver {

    record Switch(Long id, String scopeType, String scopeId, String mode, BigDecimal threshold, String provider,
            String modelVersion, String promptVersion, BigDecimal dailyCostLimit, String allowedHours, String languages,
            String fallbackAction, LocalDate effectiveFrom) {
    }

    private final JdbcTemplate jdbc;
    private final MastersApi masters;
    private final BusinessDateService businessDate;

    Optional<Switch> resolve(AiFeature feature, AiContext ctx) {
        LocalDate today = businessDate.today();
        List<Switch> rows = jdbc.query("""
                select distinct on (scope_type, scope_id) id, scope_type, scope_id, mode, confidence_threshold, provider,
                       model_version, prompt_version, daily_cost_limit, allowed_hours, languages, fallback_action, effective_from
                from cfg_ai_feature where feature_code = ? and effective_from <= ?
                order by scope_type, scope_id, effective_from desc, id desc""",
                (rs, i) -> new Switch(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getBigDecimal(5),
                        rs.getString(6), rs.getString(7), rs.getString(8), rs.getBigDecimal(9), rs.getString(10),
                        rs.getString(11), rs.getString(12), rs.getDate(13).toLocalDate()),
                feature.name(), today);
        if (ctx != null && ctx.channel() != null) {
            var c = rows.stream().filter(r -> "CHANNEL".equals(r.scopeType()) && r.scopeId().equalsIgnoreCase(ctx.channel())).findFirst();
            if (c.isPresent()) {
                return c;
            }
        }
        if (ctx != null && ctx.branchId() != null) {
            // the closest covering branch / region = the matching row whose subtree is smallest
            var b = rows.stream().filter(r -> "BRANCH".equals(r.scopeType()))
                    .map(r -> Map.entry(r, masters.branchSubtree(Long.valueOf(r.scopeId()))))
                    .filter(e -> e.getValue().contains(ctx.branchId()))
                    .min(Comparator.comparingInt(e -> e.getValue().size())).map(Map.Entry::getKey);
            if (b.isPresent()) {
                return b;
            }
        }
        if (ctx != null && ctx.productCode() != null) {
            var p = rows.stream().filter(r -> "PRODUCT".equals(r.scopeType()) && r.scopeId().equals(ctx.productCode())).findFirst();
            if (p.isPresent()) {
                return p;
            }
        }
        return rows.stream().filter(r -> "GLOBAL".equals(r.scopeType())).findFirst();
    }
}
