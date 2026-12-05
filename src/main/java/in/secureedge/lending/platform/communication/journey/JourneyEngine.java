package in.secureedge.lending.platform.communication.journey;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import in.secureedge.lending.platform.ai.api.AiContext;
import in.secureedge.lending.platform.ai.api.AiFeature;
import in.secureedge.lending.platform.ai.api.AiGateway;
import in.secureedge.lending.platform.batch.api.BusinessDateService;
import in.secureedge.lending.platform.communication.api.CommunicationApi.LoanFacts;
import in.secureedge.lending.platform.communication.api.CommunicationApi.Trigger;
import in.secureedge.lending.platform.communication.channel.CommunicationRules;
import in.secureedge.lending.platform.communication.channel.MessageDispatcher;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Turns journey steps into queued messages (Blueprint 16.4). Event triggers queue on the event's business date;
 * EOD triggers (due - N, DPD) are evaluated at the close of day D for the customer's morning of D + 1. Every message has
 * a dedupe key, so re-running EOD or re-delivering an event never sends twice.
 */
@Component
public class JourneyEngine {

    private static final Duration CACHE_TTL = Duration.ofSeconds(60);

    private final JdbcTemplate jdbc;
    private final AiGateway ai;
    private final BusinessDateService businessDate;
    private final MessageDispatcher dispatcher;
    private final CommunicationRules rules;
    private final ObjectMapper json;
    private final Clock clock;
    private volatile Cache cache;

    public JourneyEngine(JdbcTemplate jdbc, AiGateway ai, BusinessDateService businessDate, MessageDispatcher dispatcher,
            CommunicationRules rules, ObjectMapper json, Clock clock) {
        this.jdbc = jdbc;
        this.ai = ai;
        this.businessDate = businessDate;
        this.dispatcher = dispatcher;
        this.rules = rules;
        this.json = json;
        this.clock = clock;
    }

    public record Step(Long id, int stepNo, String trigger, int offsetDays, Integer dpdFrom, Integer dpdTo, String condition,
            String channel, String template, String category, boolean mandatory, boolean aiEnabled, LocalTime from,
            LocalTime to, int frequencyCap) {
    }

    private record Cache(Instant loadedAt, Map<String, List<Step>> byTrigger) {
    }

    // ------------------------------------------------------------------ triggers

    /** Event trigger inside the caller's transaction; due messages are sent after it commits. */
    public void onEvent(Trigger trigger, LoanFacts f, String eventRef) {
        LocalDate today = businessDate.today();
        Risk risk = new Risk(f);
        boolean immediate = false;
        for (Step s : steps(trigger)) {
            if (!applies(s, f, risk)) {
                continue;
            }
            LocalDate sendOn = today.plusDays(s.offsetDays());
            Map<String, String> p = base(f);
            if (trigger == Trigger.BOUNCE || trigger == Trigger.PTP_BROKEN) {
                p.put("amount", plain(f.overdue()));
                p.put("payAmount", plain(f.overdue()));
            }
            p.putAll(f.params());
            immediate |= queue(s, f, s.id() + "/" + f.loanId() + "/" + eventRef, sendOn, sendOn.plusDays(2), p) && s.offsetDays() == 0;
        }
        if (immediate) {
            afterCommit(() -> dispatcher.dispatchLoan(f.loanId()));
        }
    }

    /** EOD: the next due date and the DPD bucket decide which steps fire for tomorrow morning. */
    public void evaluateDaily(LoanFacts f, LocalDate date) {
        LocalDate morning = date.plusDays(1);
        Risk risk = new Risk(f);
        if (f.nextDueDate() != null && f.nextDueDate().isAfter(date)) {
            int n = (int) ChronoUnit.DAYS.between(morning, f.nextDueDate());
            for (Step s : steps(Trigger.DUE_MINUS_N)) {
                if (s.offsetDays() != n || !applies(s, f, risk)) {
                    continue;
                }
                Map<String, String> p = base(f);
                p.put("amount", plain(f.nextDueAmount()));
                p.put("payAmount", plain(f.nextDueAmount()));
                p.put("dueDate", f.nextDueDate().toString());
                p.putAll(f.params());
                LocalDate expires = f.nextDueDate().minusDays(1).isBefore(morning) ? morning : f.nextDueDate().minusDays(1);
                queue(s, f, s.id() + "/" + f.loanId() + "/I" + f.nextInstallmentNo() + "/V" + f.scheduleVersion(), morning,
                        expires, p);
            }
        }
        if (f.dpd() <= 0) {
            return;
        }
        LocalDate episode = date.minusDays(f.dpd() - 1L);
        for (Step s : steps(Trigger.DPD)) {
            if (f.dpd() < s.dpdFrom() || f.dpd() > s.dpdTo() || !applies(s, f, risk)) {
                continue;
            }
            if ("VOICE_BOT".equals(s.channel()) && f.dpd() > 90) {
                continue; // 16.4: legal / field only beyond 90 DPD - no bot calls, whatever the configuration says
            }
            String key;
            if (s.frequencyCap() == 0) {
                key = s.id() + "/" + f.loanId() + "/E" + episode;
            } else {
                LocalDate last = jdbc.query("""
                        select max(send_on) from com_message where step_id = ? and loan_account_id = ? and send_on >= ?
                        and dedupe_key not like '%/FB'""", rs -> rs.next() && rs.getDate(1) != null ? rs.getDate(1).toLocalDate() : null,
                        s.id(), f.loanId(), episode);
                if (last != null && ChronoUnit.DAYS.between(last, morning) < s.frequencyCap()) {
                    continue;
                }
                key = s.id() + "/" + f.loanId() + "/D" + morning;
            }
            Map<String, String> p = base(f);
            p.put("amount", plain(f.overdue()));
            p.put("payAmount", plain(f.overdue()));
            p.putAll(f.params());
            queue(s, f, key, morning, morning.plusDays(1), p);
        }
    }

    // ------------------------------------------------------------------ steps

    public List<Step> steps(Trigger t) {
        Cache c = cache;
        if (c == null || c.loadedAt().plus(CACHE_TTL).isBefore(clock.instant())) {
            c = load();
            cache = c;
        }
        return c.byTrigger().getOrDefault(t.name(), List.of());
    }

    /** Journey configuration changed: next evaluation reads it again. */
    public void invalidate() {
        cache = null;
    }

    private Cache load() {
        List<Step> all = jdbc.query("""
                select s.id, s.step_no, s.trigger, s.offset_days, s.dpd_from, s.dpd_to, s.condition, s.channel, s.template_code,
                  s.category, s.mandatory, s.ai_enabled, s.hours_from, s.hours_to, s.frequency_cap
                from com_journey_step s join com_journey j on j.code = s.journey_code
                where s.active and j.active order by s.journey_code, s.step_no""", (rs, i) -> new Step(rs.getLong(1), rs.getInt(2),
                rs.getString(3), rs.getInt(4), (Integer) rs.getObject(5, Integer.class), (Integer) rs.getObject(6, Integer.class),
                rs.getString(7), rs.getString(8), rs.getString(9), rs.getString(10), rs.getBoolean(11), rs.getBoolean(12),
                rs.getTime(13).toLocalTime(), rs.getTime(14).toLocalTime(), rs.getInt(15)));
        return new Cache(clock.instant(), all.stream().collect(Collectors.groupingBy(Step::trigger)));
    }

    private boolean applies(Step s, LoanFacts f, Risk risk) {
        return switch (s.condition()) {
            case "AUTO_DEBIT" -> f.autoDebit();
            case "NOT_AUTO_DEBIT" -> !f.autoDebit();
            case "HIGH_RISK" -> risk.high();
            default -> true;
        };
    }

    /** @return true when a new message was queued */
    private boolean queue(Step s, LoanFacts f, String key, LocalDate sendOn, LocalDate expires, Map<String, String> params) {
        LocalTime from = s.from();
        Long inference = null;
        if (s.aiEnabled() && !"VOICE_BOT".equals(s.channel()) && ai.modeFor(AiFeature.EMI_REMINDER_ORCHESTRATION,
                AiContext.of("LMS_LOAN", f.loanId(), f.productCode(), f.branchId())) != in.secureedge.lending.platform.ai.api.AiMode.OFF) {
            var r = ai.run(AiFeature.EMI_REMINDER_ORCHESTRATION, new AiContext("LMS_LOAN", f.loanId(), f.productCode(), f.branchId(),
                    s.channel(), rules.preference(f.customerId()).aiConsent()), Map.of("hoursFrom", s.from().getHour(),
                    "hoursTo", s.to().getHour(), "engagedHours", engagedHours(f.customerId())), JsonNode.class);
            inference = r.inferenceId();
            if (r.isApplied()) {
                int h = r.value().path("sendHour").asInt(s.from().getHour());
                LocalTime t = LocalTime.of(h, 0);
                if (t.isAfter(from) && t.isBefore(s.to())) {
                    from = t;
                }
            }
        }
        return jdbc.update("""
                insert into com_message (loan_account_id, customer_id, step_id, dedupe_key, channel, template_code, category, mandatory,
                  params, attachment_doc_ids, send_on, send_from, send_to, expires_on, status, ai_inference_id)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?, ?, ?, ?, 'QUEUED', ?) on conflict (dedupe_key) do nothing""",
                f.loanId(), f.customerId(), s.id(), key, s.channel(), s.template(), s.category(), s.mandatory(), write(params),
                f.attachmentDocIds().isEmpty() ? null : f.attachmentDocIds().stream().map(String::valueOf)
                        .collect(Collectors.joining(",")), sendOn, from, s.to(), expires.isBefore(sendOn) ? sendOn : expires,
                inference) > 0;
    }

    private List<Integer> engagedHours(Long customerId) {
        return jdbc.queryForList("""
                select extract(hour from coalesce(read_at, sent_at) at time zone 'Asia/Kolkata')::int from com_message
                where customer_id = ? and (read_at is not null or status = 'REPLIED') order by id desc limit 20""",
                Integer.class, customerId);
    }

    private static Map<String, String> base(LoanFacts f) {
        Map<String, String> p = new LinkedHashMap<>();
        p.put("loanNo", f.loanNo());
        p.put("productCode", String.valueOf(f.productCode()));
        p.put("branchId", String.valueOf(f.branchId()));
        p.put("dpd", String.valueOf(f.dpd()));
        if (f.emi() != null) {
            p.put("emi", plain(f.emi()));
        }
        if (f.firstEmiDate() != null) {
            p.put("firstEmiDate", f.firstEmiDate().toString());
            p.put("emiDay", ordinal(f.firstEmiDate().getDayOfMonth()));
        }
        if (f.maturityDate() != null) {
            p.put("maturityDate", f.maturityDate().toString());
        }
        p.put("how", f.autoDebit() ? "will be auto-debited from your account - please keep sufficient balance"
                : "is payable at your branch or online");
        return p;
    }

    private static String ordinal(int d) {
        String suffix = d >= 11 && d <= 13 ? "th" : switch (d % 10) {
            case 1 -> "st";
            case 2 -> "nd";
            case 3 -> "rd";
            default -> "th";
        };
        return d + suffix;
    }

    private static String plain(BigDecimal v) {
        return v == null ? "0" : v.setScale(2, java.math.RoundingMode.HALF_UP).toPlainString();
    }

    private String write(Object o) {
        try {
            return json.writeValueAsString(o);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static void afterCommit(Runnable r) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    try {
                        r.run();
                    } catch (RuntimeException e) {
                        org.slf4j.LoggerFactory.getLogger(JourneyEngine.class).warn("Immediate dispatch failed - the scheduler will retry", e);
                    }
                }
            });
        } else {
            r.run();
        }
    }

    /**
     * Bounce risk for HIGH_RISK steps, computed once per loan and only when such a step is a candidate: rules (any bounce
     * in 180 days, a broken promise, current arrears) unless NACH_BOUNCE_PREDICTION is applied (ASSIST / AUTO).
     */
    private final class Risk {

        private final LoanFacts f;
        private Boolean high;

        Risk(LoanFacts f) {
            this.f = f;
        }

        boolean high() {
            if (high == null) {
                boolean rule = f.bounces180d() > 0 || f.brokenPtps() > 0 || f.dpd() > 0;
                var r = ai.run(AiFeature.NACH_BOUNCE_PREDICTION, AiContext.of("LMS_LOAN", f.loanId(), f.productCode(), f.branchId()),
                        Map.of("bounces180d", f.bounces180d(), "brokenPtps", f.brokenPtps(), "dpd", f.dpd(), "autoDebit",
                                f.autoDebit()), JsonNode.class);
                high = r.isApplied() ? r.value().path("highRisk").asBoolean(rule) : rule;
            }
            return high;
        }
    }
}
