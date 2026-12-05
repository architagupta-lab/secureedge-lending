package in.secureedge.lending.platform.ai.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import in.secureedge.lending.platform.ai.api.AiContext;
import in.secureedge.lending.platform.ai.api.AiFeature;
import in.secureedge.lending.platform.ai.api.AiGateway;
import in.secureedge.lending.platform.ai.api.AiMode;
import in.secureedge.lending.platform.ai.api.AiResult;
import in.secureedge.lending.platform.ai.api.AiResult.Status;
import in.secureedge.lending.platform.ai.provider.AiProvider;
import in.secureedge.lending.platform.notification.api.NotificationApi;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Blueprint 16.6 gateway. AI problems never throw: they return a fallback result and are logged. */
@Service
class AiGatewayService implements AiGateway {

    private static final Logger log = LoggerFactory.getLogger(AiGatewayService.class);
    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");

    private final AiSwitchResolver switches;
    private final Map<String, AiProvider> providers;
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final Clock clock;
    private final NotificationApi notifications;
    /** inference log / suspension commit independently of the caller (kept even if the business transaction rolls back) */
    private final TransactionTemplate own;

    @Value("${secureedge.ai.error-window:20}")
    private int errorWindow;

    @Value("${secureedge.ai.max-error-rate:0.5}")
    private BigDecimal maxErrorRate;

    AiGatewayService(AiSwitchResolver switches, List<AiProvider> providers, JdbcTemplate jdbc, ObjectMapper json, Clock clock,
            NotificationApi notifications, PlatformTransactionManager txManager) {
        this.switches = switches;
        this.providers = providers.stream().collect(Collectors.toMap(AiProvider::code, Function.identity()));
        this.jdbc = jdbc;
        this.json = json;
        this.clock = clock;
        this.notifications = notifications;
        this.own = new TransactionTemplate(txManager);
        this.own.setPropagationBehavior(TransactionTemplate.PROPAGATION_REQUIRES_NEW);
    }

    @Override
    public AiMode modeFor(AiFeature feature, AiContext ctx) {
        if (killed() || suspended(feature) != null) {
            return AiMode.OFF;
        }
        return switches.resolve(feature, ctx).map(s -> AiMode.valueOf(s.mode())).orElse(AiMode.OFF);
    }

    @Override
    public <T> AiResult<T> run(AiFeature feature, AiContext ctx, Object input, Class<T> outputType) {
        try {
            return doRun(feature, ctx, input, outputType);
        } catch (RuntimeException e) {
            log.error("AI gateway failure for {} - falling back", feature, e);
            return AiResult.unavailable(feature, AiMode.OFF, Status.ERROR, "AI unavailable - manual process applies");
        }
    }

    private <T> AiResult<T> doRun(AiFeature feature, AiContext ctx, Object input, Class<T> outputType) {
        if (killed()) {
            return AiResult.unavailable(feature, AiMode.OFF, Status.KILLED, "AI kill switch is on - manual process applies");
        }
        String suspension = suspended(feature);
        if (suspension != null) {
            return AiResult.unavailable(feature, AiMode.OFF, Status.OFF, "Feature suspended: " + suspension);
        }
        var sw = switches.resolve(feature, ctx).orElse(null);
        AiMode mode = sw == null ? AiMode.OFF : AiMode.valueOf(sw.mode());
        if (mode == AiMode.OFF) {
            return AiResult.unavailable(feature, AiMode.OFF, Status.OFF, "Feature is OFF");
        }
        if (!withinHours(sw.allowedHours())) {
            return AiResult.unavailable(feature, mode, Status.OUTSIDE_HOURS, "Outside allowed hours " + sw.allowedHours());
        }
        if (feature.customerFacing() && (ctx == null || !ctx.consentGiven())) {
            return AiResult.unavailable(feature, mode, Status.NO_CONSENT, "No customer consent for AI processing (DPDP)");
        }
        if (sw.dailyCostLimit() != null && costToday(feature).compareTo(sw.dailyCostLimit()) >= 0) {
            suspend(feature, "daily cost limit " + sw.dailyCostLimit() + " reached");
            return AiResult.unavailable(feature, mode, Status.COST_LIMIT, "Daily cost limit reached");
        }
        AiProvider provider = providers.get(sw.provider());
        if (provider == null || !provider.supports(feature) || !approved(sw.provider(), sw.modelVersion())) {
            return log(feature, ctx, mode, sw, null, null, Status.ERROR,
                    "Provider " + sw.provider() + "/" + sw.modelVersion() + " not available or not approved in the model registry", 0);
        }
        JsonNode raw = AiInputGuard.stripAadhaar(json.valueToTree(input));
        if (feature.customerText()) {
            String hit = AiInputGuard.injection(raw);
            if (hit != null) {
                return log(feature, ctx, mode, sw, raw, null, Status.BLOCKED_INPUT,
                        "Customer text looks like a prompt-injection attempt (\"" + hit + "\") - routed to a human", 0);
            }
        }
        JsonNode sent = provider.external() ? AiInputGuard.maskPii(raw) : raw;
        long t0 = System.nanoTime();
        AiProvider.Output out;
        try {
            out = provider.invoke(feature, sw.promptVersion(), sent);
        } catch (RuntimeException e) {
            int ms = (int) ((System.nanoTime() - t0) / 1_000_000);
            AiResult<T> r = log(feature, ctx, mode, sw, sent, null, Status.ERROR, "Provider error: " + e.getClass().getSimpleName(), ms);
            checkErrorRate(feature);
            return r;
        }
        int ms = (int) ((System.nanoTime() - t0) / 1_000_000);
        Status status;
        if (mode == AiMode.SHADOW) {
            status = Status.SHADOW;
        } else if (out.confidence() == null || out.confidence().compareTo(sw.threshold()) < 0) {
            status = Status.LOW_CONFIDENCE;
        } else {
            status = Status.APPLIED;
        }
        Long id = insertLog(feature, ctx, mode, sw, provider.code(), sent, out.value(), out.confidence(), out.reasons(), ms,
                out.cost(), out.modelVersion() != null ? out.modelVersion() : sw.modelVersion(), status);
        T value = outputType == JsonNode.class ? outputType.cast(out.value()) : json.convertValue(out.value(), outputType);
        if (mode == AiMode.SHADOW) {
            value = null; // users see nothing in SHADOW
        }
        return new AiResult<>(feature, mode, status, value, out.confidence(), out.reasons(), id);
    }

    private <T> AiResult<T> log(AiFeature f, AiContext ctx, AiMode mode, AiSwitchResolver.Switch sw, JsonNode input,
            JsonNode output, Status status, String reason, int ms) {
        Long id = insertLog(f, ctx, mode, sw, sw.provider(), input, output, null, List.of(reason), ms, BigDecimal.ZERO,
                sw.modelVersion(), status);
        return new AiResult<>(f, mode, status, null, null, List.of(reason), id);
    }

    private Long insertLog(AiFeature f, AiContext ctx, AiMode mode, AiSwitchResolver.Switch sw, String provider, JsonNode input,
            JsonNode output, BigDecimal confidence, List<String> reasons, int ms, BigDecimal cost, String modelVersion,
            Status status) {
        String inputText = input == null ? null : AiInputGuard.maskPii(input).toString(); // the log never holds raw PII
        return own.execute(tx -> jdbc.queryForObject("""
                insert into ai_inference_log (feature_code, entity_type, entity_id, mode, status, provider, input_ref, input_masked,
                  output, confidence, reasons, latency_ms, cost, model_version, prompt_version, applied, at)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?::jsonb, ?, ?, ?, ?, ?, ?) returning id""", Long.class,
                f.name(), ctx == null ? null : ctx.entityType(), ctx == null ? null : ctx.entityId(), mode.name(), status.name(),
                provider, input == null ? null : sha256(input.toString()),
                inputText == null ? null : inputText.substring(0, Math.min(inputText.length(), 4000)),
                output == null ? null : output.toString(), confidence, write(reasons), ms, cost == null ? BigDecimal.ZERO : cost,
                modelVersion, sw.promptVersion(), status == Status.APPLIED, Timestamp.from(clock.instant())));
    }

    // ------------------------------------------------------------------ guards

    private boolean killed() {
        return Boolean.TRUE.equals(jdbc.queryForObject("select kill_switch from cfg_ai_global where id = 1", Boolean.class));
    }

    private String suspended(AiFeature f) {
        return jdbc.query("select reason from ai_feature_suspension where feature_code = ? and cleared_at is null",
                rs -> rs.next() ? rs.getString(1) : null, f.name());
    }

    private boolean approved(String provider, String version) {
        Long n = jdbc.queryForObject("select count(*) from ai_model_registry where model_code = ? and version = ? and status = 'APPROVED'",
                Long.class, provider, version);
        return n != null && n > 0;
    }

    private BigDecimal costToday(AiFeature f) {
        return jdbc.queryForObject("""
                select coalesce(sum(cost), 0) from ai_inference_log where feature_code = ?
                and (at at time zone 'Asia/Kolkata')::date = ?""", BigDecimal.class, f.name(),
                clock.instant().atZone(IST).toLocalDate());
    }

    private boolean withinHours(String hours) {
        if (hours == null || hours.isBlank()) {
            return true;
        }
        String[] p = hours.split("-");
        LocalTime t = clock.instant().atZone(IST).toLocalTime();
        return !t.isBefore(LocalTime.parse(p[0].trim())) && t.isBefore(LocalTime.parse(p[1].trim()));
    }

    /** Blueprint 16.8: automatic OFF when the error rate crosses the limit. */
    private void checkErrorRate(AiFeature f) {
        List<String> recent = jdbc.queryForList("""
                select status from ai_inference_log where feature_code = ? and status not in ('OFF','KILLED')
                order by id desc limit ?""", String.class, f.name(), errorWindow);
        long errors = recent.stream().filter("ERROR"::equals).count();
        BigDecimal limit = maxErrorRate.multiply(BigDecimal.valueOf(recent.size())).setScale(0, java.math.RoundingMode.CEILING);
        if (recent.size() >= Math.min(errorWindow, 5) && BigDecimal.valueOf(errors).compareTo(limit) >= 0) {
            suspend(f, errors + " errors in the last " + recent.size() + " calls");
        }
    }

    private void suspend(AiFeature f, String reason) {
        Integer n = own.execute(tx -> jdbc.update("""
                insert into ai_feature_suspension (feature_code, reason, suspended_at) select ?, ?, now()
                where not exists (select 1 from ai_feature_suspension where feature_code = ? and cleared_at is null)""",
                f.name(), reason, f.name()));
        if (n != null && n > 0) {
            log.warn("AI feature {} automatically switched OFF: {}", f, reason);
            try {
                notifications.alertOps("AI feature " + f + " switched OFF", reason);
            } catch (RuntimeException e) {
                log.error("Could not alert ops about the AI suspension", e);
            }
        }
    }

    private String write(Object o) {
        try {
            return json.writeValueAsString(o);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String sha256(String s) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
