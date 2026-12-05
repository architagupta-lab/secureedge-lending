package in.secureedge.lending.los.underwriting.service;

import in.secureedge.lending.los.underwriting.dto.UnderwritingViews;

import in.secureedge.lending.los.application.api.ApplicationApi;
import in.secureedge.lending.los.application.api.ApplicationSummaryDto;
import in.secureedge.lending.los.credit.api.CreditApi;
import in.secureedge.lending.los.underwriting.api.UnderwritingApi;
import in.secureedge.lending.los.underwriting.model.AppraisalNote;
import in.secureedge.lending.los.underwriting.repository.AppraisalNoteRepository;
import in.secureedge.lending.los.underwriting.model.Deviation;
import in.secureedge.lending.los.underwriting.repository.DeviationRepository;
import in.secureedge.lending.los.underwriting.model.PolicyResult;
import in.secureedge.lending.los.underwriting.repository.PolicyResultRepository;
import in.secureedge.lending.platform.audit.api.AuditApi;
import in.secureedge.lending.platform.batch.api.BusinessDateService;
import in.secureedge.lending.platform.common.security.UserContext;
import in.secureedge.lending.platform.common.exception.AccessDeniedBusinessException;
import in.secureedge.lending.platform.common.exception.BusinessException;
import in.secureedge.lending.platform.common.exception.NotFoundException;
import in.secureedge.lending.platform.product.api.ProductApi;
import in.secureedge.lending.platform.product.api.ProductDto;
import in.secureedge.lending.platform.rules.api.RulesApi;
import in.secureedge.lending.platform.rules.api.RulesApi.RuleOutcome;
import in.secureedge.lending.platform.user.api.UserApi;
import in.secureedge.lending.platform.workflow.api.DelegationApi;
import in.secureedge.lending.platform.workflow.api.DelegationApi.Authority;
import in.secureedge.lending.platform.workflow.api.TaskApi;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Underwriting use-cases (LOS stage 5). */
@Service
@RequiredArgsConstructor
public class UnderwritingService implements UnderwritingApi {

    private static final String AUDIT = "LOS_UNDERWRITING";
    private static final String TASK_ENTITY = "LOS_APPLICATION";

    private final ApplicationApi applications;
    private final CreditApi credit;
    private final RulesApi rules;
    private final ProductApi products;
    private final DelegationApi delegation;
    private final TaskApi tasks;
    private final UserApi users;
    private final BusinessDateService businessDate;
    private final AuditApi audit;
    private final PolicyResultRepository results;
    private final DeviationRepository deviations;
    private final AppraisalNoteRepository notes;

    // ------------------------------------------------------------------ commands

    /** POST /policy-check: evaluates all rules, records results, (re)creates deviations for this run. */
    @Transactional
    public void policyCheck(Long appId, UserContext user) {
        ApplicationSummaryDto app = stage(appId, user, "UNDERWRITING");
        Map<String, Object> ctx = credit.policyContext(appId)
                .orElseThrow(() -> new BusinessException("UW-101", "No credit assessment found"));
        List<RuleOutcome> outcomes = rules.evaluate(app.productCode(), businessDate.today(), ctx);
        int run = results.lastRun(appId) + 1;
        Map<String, String> previousJustification = new LinkedHashMap<>();
        for (Deviation d : deviations.findByApplicationIdOrderByIdAsc(appId)) {
            if (d.getStatus() == Deviation.Status.PENDING) {
                if (d.getJustification() != null) {
                    previousJustification.put(d.getRuleCode(), d.getJustification());
                }
                d.supersede();
            }
        }
        for (RuleOutcome o : outcomes) {
            results.save(new PolicyResult(appId, run, o.ruleCode(), o.version(), o.description(), o.expression(),
                    o.severity(), o.level(), o.result(), o.actual()));
            if (o.failed() && "DEVIATION".equals(o.severity())) {
                deviations.save(new Deviation(appId, run, o.ruleCode(), o.level(), o.description(), o.actual(),
                        previousJustification.get(o.ruleCode())));
            }
        }
        audit.record(AUDIT, appId, "POLICY_CHECK", null, Map.of("run", run, "failed", outcomes.stream()
                .filter(RuleOutcome::failed).map(o -> o.ruleCode() + ":" + o.result()).toList()));
    }

    @Transactional
    public void justify(Long appId, Long deviationId, String text, UserContext user) {
        stage(appId, user, "UNDERWRITING");
        Deviation d = deviation(appId, deviationId);
        d.justify(text);
        audit.record(AUDIT, d.getId(), "JUSTIFY", null, Map.of("ruleCode", d.getRuleCode(), "justification", text));
    }

    @Transactional
    public void appraise(Long appId, String recommendation, BigDecimal amount, int tenure, String text, UserContext user) {
        ApplicationSummaryDto app = stage(appId, user, "UNDERWRITING");
        ProductDto p = products.findById(app.productId()).orElseThrow();
        require(amount.compareTo(app.requestedAmount()) <= 0, "UW-102", "Recommended amount cannot exceed the requested amount");
        require(amount.compareTo(p.minAmount()) >= 0, "UW-102", "Recommended amount is below the product minimum");
        require(tenure >= p.minTenureMonths() && tenure <= p.maxTenureMonths(), "UW-103",
                "Tenure must be " + p.minTenureMonths() + "-" + p.maxTenureMonths() + " months");
        AppraisalNote n = notes.save(new AppraisalNote(appId, user.userId(), recommendation, amount, tenure, text));
        audit.record(AUDIT, n.getId(), "APPRAISAL", null, Map.of("recommendation", recommendation,
                "recommendedAmount", amount, "recommendedTenure", tenure));
    }

    /** UNDERWRITING -> DEVIATION_APPROVAL (pending deviations) or PENDING_SANCTION; opens the right task. */
    @Transactional
    public String submit(Long appId, UserContext user) {
        ApplicationSummaryDto app = stage(appId, user, "UNDERWRITING");
        List<String> blockers = blockers(appId);
        require(blockers.isEmpty(), "UW-104", String.join("; ", blockers));
        AppraisalNote note = notes.findFirstByApplicationIdOrderByIdDesc(appId).orElseThrow();
        List<Deviation> pending = current(appId).stream().filter(d -> d.getStatus() == Deviation.Status.PENDING).toList();
        if (!pending.isEmpty()) {
            int level = pending.stream().mapToInt(Deviation::getLevel).max().orElse(1);
            Authority a = delegation.requiredAuthority(app.productCode(), BigDecimal.ZERO, level);
            applications.moveStage(appId, "UNDERWRITING", "DEVIATION_APPROVAL", "SUBMIT_DEVIATIONS", null, user);
            tasks.open(TASK_ENTITY, appId, app.applicationNo(), "DEVIATION_APPROVAL", a.roleCode(), a.branchType(),
                    app.branchId(), pending.size() + " deviation(s), up to L" + level);
            return "DEVIATION_APPROVAL";
        }
        openSanctionTask(app, note.getRecommendedAmount(), 0, "Recommended " + note.getRecommendation());
        applications.moveStage(appId, "UNDERWRITING", "PENDING_SANCTION", "SUBMIT_SANCTION", null, user);
        return "PENDING_SANCTION";
    }

    /** Deviation authority decision (Blueprint 4.3 DEVIATION_APPROVAL -> PENDING_SANCTION / REJECTED). */
    @Transactional
    public String decideDeviation(Long appId, Long deviationId, boolean approve, String remarks, UserContext user) {
        ApplicationSummaryDto app = stage(appId, user, "DEVIATION_APPROVAL");
        Deviation d = deviation(appId, deviationId);
        assertChecker(app, user);
        Authority a = delegation.authorityOf(user, app.productCode()).orElseThrow(() ->
                new AccessDeniedBusinessException("WF-101", "You have no delegation for this product"));
        if (a.maxDeviationLevel() < d.getLevel()) {
            throw new AccessDeniedBusinessException("WF-101", "Deviation L" + d.getLevel()
                    + " is above your delegation (L" + a.maxDeviationLevel() + ")");
        }
        d.decide(approve, user.userId(), remarks, Instant.now());
        audit.record(AUDIT, d.getId(), approve ? "DEVIATION_APPROVE" : "DEVIATION_REJECT", null,
                Map.of("ruleCode", d.getRuleCode(), "level", d.getLevel(), "remarks", remarks == null ? "" : remarks));
        if (!approve) {
            tasks.close(TASK_ENTITY, appId, "DEVIATION_REJECTED", user.userId());
            applications.reject(appId, "DEVIATION_REJECTED", "Deviation " + d.getRuleCode() + " rejected: " + remarks, user);
            return "REJECTED";
        }
        boolean anyPending = current(appId).stream().anyMatch(x -> x.getStatus() == Deviation.Status.PENDING);
        if (anyPending) {
            return "DEVIATION_APPROVAL";
        }
        tasks.close(TASK_ENTITY, appId, "DEVIATIONS_APPROVED", user.userId());
        AppraisalNote note = notes.findFirstByApplicationIdOrderByIdDesc(appId).orElseThrow();
        openSanctionTask(app, note.getRecommendedAmount(), maxApprovedDeviationLevel(appId), "Deviations approved");
        applications.moveStage(appId, "DEVIATION_APPROVAL", "PENDING_SANCTION", "DEVIATIONS_APPROVED", null, user);
        return "PENDING_SANCTION";
    }

    // ------------------------------------------------------------------ queries

    @Transactional(readOnly = true)
    public UnderwritingViews.Summary summary(Long appId, UserContext user) {
        ApplicationSummaryDto app = applications.getVisible(appId, user);
        int run = results.lastRun(appId);
        List<PolicyResult> latest = run == 0 ? List.of() : results.findByApplicationIdAndRunNoOrderByIdAsc(appId, run);
        List<Deviation> devs = current(appId);
        Optional<AppraisalNote> note = notes.findFirstByApplicationIdOrderByIdDesc(appId);
        Map<Long, String> names = users.displayNames(Stream.concat(devs.stream().map(Deviation::getDecidedBy),
                note.map(AppraisalNote::getAnalystId).stream()).filter(Objects::nonNull).collect(Collectors.toSet()));
        Optional<Authority> mine = delegation.authorityOf(user, app.productCode());
        boolean uwStage = "UNDERWRITING".equals(app.status());
        boolean devStage = "DEVIATION_APPROVAL".equals(app.status());
        boolean checker = !Objects.equals(app.createdBy(), user.userId())
                && note.map(n -> !Objects.equals(n.getAnalystId(), user.userId())).orElse(true);
        List<UnderwritingViews.DeviationView> devViews = devs.stream().map(d -> new UnderwritingViews.DeviationView(
                d.getId(), d.getRuleCode(), d.getLevel(), d.getDescription(), d.getActualValue(), d.getJustification(),
                d.getStatus().name(), names.get(d.getDecidedBy()), d.getDecidedAt(), d.getDecisionRemarks(),
                devStage && d.getStatus() == Deviation.Status.PENDING && checker && user.hasPermission("LOS_DEVIATION:DECIDE")
                        && mine.map(a -> a.maxDeviationLevel() >= d.getLevel()).orElse(false))).toList();
        List<String> blockers = uwStage ? blockers(appId) : List.of();
        return new UnderwritingViews.Summary(appId, app.status(), run,
                latest.stream().map(r -> new UnderwritingViews.RuleView(r.getRuleCode(), r.getRuleVersion(),
                        r.getDescription(), r.getExpression(), r.getSeverity(), r.getDeviationLevel(), r.getResult(),
                        r.getActualValue())).toList(),
                devViews,
                note.map(n -> new UnderwritingViews.NoteView(n.getRecommendation(), n.getRecommendedAmount(),
                        n.getRecommendedTenure(), n.getNotes(), names.get(n.getAnalystId()), n.getCreatedAt())).orElse(null),
                credit.snapshot(appId).orElse(null), blockers,
                new UnderwritingViews.Actions(uwStage && user.hasPermission("LOS_UW:POLICY_CHECK"),
                        uwStage && user.hasPermission("LOS_UW:APPRAISE"),
                        uwStage && blockers.isEmpty() && user.hasPermission("LOS_UW:SUBMIT")));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Appraisal> latestAppraisal(Long appId) {
        return notes.findFirstByApplicationIdOrderByIdDesc(appId).map(n -> new Appraisal(n.getAnalystId(),
                n.getRecommendation(), n.getRecommendedAmount(), n.getRecommendedTenure(), n.getNotes()));
    }

    @Override
    @Transactional(readOnly = true)
    public int maxApprovedDeviationLevel(Long appId) {
        return current(appId).stream().filter(d -> d.getStatus() == Deviation.Status.APPROVED)
                .mapToInt(Deviation::getLevel).max().orElse(0);
    }

    @Override
    @Transactional(readOnly = true)
    public Set<String> approvedDeviationRules(Long appId) {
        return current(appId).stream().filter(d -> d.getStatus() == Deviation.Status.APPROVED)
                .map(Deviation::getRuleCode).collect(Collectors.toSet());
    }

    // ------------------------------------------------------------------ internals

    /** What stops submission: no policy run, failing hard rule, unjustified deviation, no appraisal note. */
    private List<String> blockers(Long appId) {
        List<String> b = new ArrayList<>();
        int run = results.lastRun(appId);
        if (run == 0) {
            b.add("Run the policy check");
        } else {
            results.findByApplicationIdAndRunNoOrderByIdAsc(appId, run).stream()
                    .filter(r -> "HARD_REJECT".equals(r.getSeverity()) && !"PASS".equals(r.getResult()))
                    .forEach(r -> b.add("Hard-reject rule " + r.getRuleCode() + " fails - cancel the application"));
            current(appId).stream().filter(d -> d.getStatus() == Deviation.Status.PENDING
                            && (d.getJustification() == null || d.getJustification().isBlank()))
                    .forEach(d -> b.add("Justify deviation " + d.getRuleCode()));
        }
        if (notes.findFirstByApplicationIdOrderByIdDesc(appId).isEmpty()) {
            b.add("Write the appraisal note");
        }
        return b;
    }

    /** Deviations of the latest policy run. */
    private List<Deviation> current(Long appId) {
        int run = results.lastRun(appId);
        return deviations.findByApplicationIdOrderByIdAsc(appId).stream().filter(d -> d.getRunNo() == run).toList();
    }

    private void openSanctionTask(ApplicationSummaryDto app, BigDecimal amount, int level, String remarks) {
        Authority a = delegation.requiredAuthority(app.productCode(), amount, level);
        tasks.open(TASK_ENTITY, app.id(), app.applicationNo(), "PENDING_SANCTION", a.roleCode(), a.branchType(),
                app.branchId(), remarks);
    }

    private void assertChecker(ApplicationSummaryDto app, UserContext user) {
        boolean appraiser = notes.findFirstByApplicationIdOrderByIdDesc(app.id())
                .map(n -> Objects.equals(n.getAnalystId(), user.userId())).orElse(false);
        if (Objects.equals(app.createdBy(), user.userId()) || appraiser) {
            throw new AccessDeniedBusinessException("UW-105",
                    "Maker-checker: the maker or the appraising analyst cannot approve this case");
        }
    }

    private Deviation deviation(Long appId, Long id) {
        return deviations.findById(id).filter(d -> d.getApplicationId().equals(appId))
                .orElseThrow(() -> new NotFoundException("UW-404", "Deviation not found"));
    }

    private ApplicationSummaryDto stage(Long appId, UserContext user, String stage) {
        ApplicationSummaryDto app = applications.getVisible(appId, user);
        require(stage.equals(app.status()), "UW-100", "Allowed only in " + stage + " (current: " + app.status() + ")");
        return app;
    }

    private static void require(boolean ok, String code, String msg) {
        if (!ok) {
            throw new BusinessException(code, msg);
        }
    }
}
