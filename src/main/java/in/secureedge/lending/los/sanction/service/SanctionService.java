package in.secureedge.lending.los.sanction.service;

import in.secureedge.lending.los.sanction.config.SanctionProperties;
import in.secureedge.lending.los.sanction.dto.SanctionViews;

import in.secureedge.lending.los.application.api.ApplicationApi;
import in.secureedge.lending.los.application.api.ApplicationSummaryDto;
import in.secureedge.lending.los.credit.api.CreditApi;
import in.secureedge.lending.los.credit.api.CreditApi.CreditSnapshot;
import in.secureedge.lending.los.sanction.api.SanctionApi;
import in.secureedge.lending.los.sanction.api.event.ApplicationSanctionedEvent;
import in.secureedge.lending.los.sanction.model.Sanction;
import in.secureedge.lending.los.sanction.model.SanctionQuery;
import in.secureedge.lending.los.sanction.repository.SanctionQueryRepository;
import in.secureedge.lending.los.sanction.repository.SanctionRepository;
import in.secureedge.lending.los.underwriting.api.UnderwritingApi;
import in.secureedge.lending.los.underwriting.api.UnderwritingApi.Appraisal;
import in.secureedge.lending.platform.audit.api.AuditApi;
import in.secureedge.lending.platform.batch.api.BusinessDateService;
import in.secureedge.lending.platform.common.security.UserContext;
import in.secureedge.lending.platform.common.exception.AccessDeniedBusinessException;
import in.secureedge.lending.platform.common.exception.BusinessException;
import in.secureedge.lending.platform.common.finance.EmiCalculator;
import in.secureedge.lending.platform.common.finance.FeeCalculator;
import in.secureedge.lending.platform.common.money.Money;
import in.secureedge.lending.platform.common.money.Rate;
import in.secureedge.lending.platform.masters.api.MastersApi;
import in.secureedge.lending.platform.product.api.ProductApi;
import in.secureedge.lending.platform.product.api.ProductDto;
import in.secureedge.lending.platform.user.api.UserApi;
import in.secureedge.lending.platform.workflow.api.DelegationApi;
import in.secureedge.lending.platform.workflow.api.DelegationApi.Authority;
import in.secureedge.lending.platform.workflow.api.TaskApi;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Sanction decisions (LOS stage 6). */
@Service
@RequiredArgsConstructor
@EnableConfigurationProperties(SanctionProperties.class)
public class SanctionService implements SanctionApi {

    private static final String AUDIT = "LOS_SANCTION";
    private static final String TASK_ENTITY = "LOS_APPLICATION";

    private final ApplicationApi applications;
    private final UnderwritingApi underwriting;
    private final CreditApi credit;
    private final ProductApi products;
    private final MastersApi masters;
    private final DelegationApi delegation;
    private final TaskApi tasks;
    private final UserApi users;
    private final BusinessDateService businessDate;
    private final AuditApi audit;
    private final SanctionRepository sanctions;
    private final SanctionQueryRepository queries;
    private final SanctionProperties props;
    private final ApplicationEventPublisher events;
    private final JdbcTemplate jdbc;

    public record Terms(BigDecimal amount, BigDecimal roi, int tenureMonths, List<ConditionInput> conditions,
            String remarks) {
    }

    public record ConditionInput(String text, String type) {
    }

    // ------------------------------------------------------------------ decisions

    @Transactional
    public Long approve(Long appId, Terms t, UserContext user) {
        ApplicationSummaryDto app = stage(appId, user, "PENDING_SANCTION");
        assertChecker(app, user);
        Sanction s = createSanction(app, t, user, null);
        tasks.close(TASK_ENTITY, appId, "APPROVED", user.userId());
        applications.moveStage(appId, "PENDING_SANCTION", "SANCTIONED", "SANCTION", t.remarks(), user);
        publish(s, false);
        return s.getId();
    }

    @Transactional
    public void reject(Long appId, String reasonCode, String remarks, UserContext user) {
        ApplicationSummaryDto app = stage(appId, user, "PENDING_SANCTION");
        assertChecker(app, user);
        tasks.close(TASK_ENTITY, appId, "REJECTED", user.userId());
        applications.reject(appId, reasonCode, remarks, user);
    }

    /** SEND_BACK: PENDING_SANCTION -> QUERY_RAISED; the analyst answers and sends the case back. */
    @Transactional
    public void sendBack(Long appId, String query, UserContext user) {
        ApplicationSummaryDto app = stage(appId, user, "PENDING_SANCTION");
        assertChecker(app, user);
        queries.save(new SanctionQuery(appId, user.userId(), query, Instant.now()));
        tasks.close(TASK_ENTITY, appId, "SENT_BACK", user.userId());
        applications.moveStage(appId, "PENDING_SANCTION", "QUERY_RAISED", "SEND_BACK", query, user);
        tasks.open(TASK_ENTITY, appId, app.applicationNo(), "QUERY_RAISED", "CREDIT_ANALYST", null, app.branchId(),
                "Query: " + query);
    }

    /**
     * RECOMMEND: the case is beyond the user's powers; it is routed to the lowest authority that can
     * approve it, with the recommendation recorded.
     */
    @Transactional
    public String recommend(Long appId, BigDecimal amount, String remarks, UserContext user) {
        ApplicationSummaryDto app = stage(appId, user, "PENDING_SANCTION");
        assertChecker(app, user);
        int level = underwriting.maxApprovedDeviationLevel(appId);
        Optional<Authority> mine = delegation.authorityOf(user, app.productCode());
        if (mine.isPresent() && mine.get().covers(amount, level)) {
            throw new BusinessException("SAN-105", "This case is within your powers - approve, reject or send back");
        }
        Authority next = delegation.requiredAuthority(app.productCode(), amount, level);
        tasks.open(TASK_ENTITY, appId, app.applicationNo(), "PENDING_SANCTION", next.roleCode(), next.branchType(),
                app.branchId(), "Recommended by " + user.username() + ": " + remarks);
        audit.record(AUDIT, appId, "RECOMMEND", null, Map.of("amount", amount, "to", next.roleCode() + "@"
                + next.branchType(), "remarks", remarks));
        return next.branchType();
    }

    /** Answer to a query: QUERY_RAISED -> UNDERWRITING (re-assess) or DOCS_PENDING (more documents). */
    @Transactional
    public void resolveQuery(Long appId, String response, String target, UserContext user) {
        ApplicationSummaryDto app = stage(appId, user, "QUERY_RAISED");
        SanctionQuery q = queries.findFirstByApplicationIdOrderByIdDesc(appId).orElseThrow();
        q.resolve(response, target, user.userId(), Instant.now());
        tasks.close(TASK_ENTITY, appId, "QUERY_ANSWERED", user.userId());
        applications.moveStage(appId, "QUERY_RAISED", target, "QUERY_RESOLVED", response, user);
        audit.record(AUDIT, q.getId(), "QUERY_RESOLVED", null, Map.of("target", target, "response", response,
                "applicationNo", app.applicationNo()));
    }

    /** Re-sanction while SANCTIONED (before acceptance): new sanction row, previous one SUPERSEDED (Blueprint 4.4). */
    @Transactional
    public Long revise(Long appId, Terms t, UserContext user) {
        ApplicationSummaryDto app = stage(appId, user, "SANCTIONED");
        assertChecker(app, user);
        Sanction current = sanctions.findFirstByApplicationIdAndStatusInOrderByIdDesc(appId, List.of(Sanction.Status.ACTIVE))
                .orElseThrow(() -> new BusinessException("SAN-106", "No active sanction to revise"));
        current.supersede();
        sanctions.flush();
        Sanction s = createSanction(app, t, user, current.getId());
        audit.record(AUDIT, s.getId(), "RESANCTION", Map.of("sanctionNo", current.getSanctionNo(),
                "amount", current.getAmount(), "roi", current.getRoi()), Map.of("sanctionNo", s.getSanctionNo(),
                "amount", s.getAmount(), "roi", s.getRoi()));
        publish(s, true);
        return s.getId();
    }

    /**
     * Expires ACTIVE sanctions past their validity: sanction EXPIRED, application SANCTIONED -> EXPIRED.
     * Called by the EOD SanctionExpiryJob (Blueprint 13.1 #9) for the business date.
     *
     * @return number of sanctions expired
     */
    @Transactional
    public int expireDue(LocalDate businessDay) {
        int n = 0;
        for (Sanction s : sanctions.findByStatusAndValidTillBefore(Sanction.Status.ACTIVE, businessDay)) {
            s.expire();
            applications.moveStage(s.getApplicationId(), "SANCTIONED", "EXPIRED", "SANCTION_EXPIRED",
                    "Sanction " + s.getSanctionNo() + " valid till " + s.getValidTill(), UserContext.system());
            n++;
        }
        return n;
    }

    @Override
    @Transactional
    public void markAccepted(Long appId) {
        Sanction s = sanctions.findFirstByApplicationIdAndStatusInOrderByIdDesc(appId, List.of(Sanction.Status.ACTIVE))
                .orElseThrow(() -> new BusinessException("SAN-106", "No active sanction"));
        s.accept();
        audit.record(AUDIT, s.getId(), "ACCEPTED_BY_CUSTOMER", null, Map.of("sanctionNo", s.getSanctionNo()));
    }

    @Override
    @Transactional
    public void clearCondition(Long appId, Long conditionId, Long userId, String remarks) {
        Sanction s = sanctions.findFirstByApplicationIdAndStatusInOrderByIdDesc(appId,
                        List.of(Sanction.Status.ACTIVE, Sanction.Status.ACCEPTED))
                .orElseThrow(() -> new BusinessException("SAN-106", "No current sanction"));
        var c = s.getConditions().stream().filter(x -> x.getId().equals(conditionId)).findFirst()
                .orElseThrow(() -> new in.secureedge.lending.platform.common.exception.NotFoundException("SAN-404",
                        "Condition not found"));
        c.clear(userId, remarks, Instant.now());
        audit.record(AUDIT, s.getId(), "CONDITION_CLEARED", null, Map.of("condition", c.getConditionText(),
                "remarks", remarks));
    }

    /** EOD SanctionExpiryJob items (Blueprint 13.1 #9). */
    @Transactional(readOnly = true)
    public List<Long> dueForExpiry(LocalDate businessDay) {
        return sanctions.findByStatusAndValidTillBefore(Sanction.Status.ACTIVE, businessDay).stream().map(Sanction::getId).toList();
    }

    /** Expires one sanction (EOD, own transaction per item). */
    @Transactional
    public void expireOne(Long sanctionId, LocalDate businessDay) {
        Sanction s = sanctions.findById(sanctionId).orElseThrow();
        if (s.getStatus() != Sanction.Status.ACTIVE || !s.getValidTill().isBefore(businessDay)) {
            return; // idempotent
        }
        s.expire();
        applications.moveStage(s.getApplicationId(), "SANCTIONED", "EXPIRED", "SANCTION_EXPIRED",
                "Sanction " + s.getSanctionNo() + " valid till " + s.getValidTill(), UserContext.system());
    }

    // ------------------------------------------------------------------ queries

    @Override
    @Transactional(readOnly = true)
    public Optional<SanctionTerms> currentSanction(Long appId) {
        return sanctions.findFirstByApplicationIdAndStatusInOrderByIdDesc(appId,
                List.of(Sanction.Status.ACTIVE, Sanction.Status.ACCEPTED)).map(SanctionService::terms);
    }

    @Transactional(readOnly = true)
    public SanctionViews.Summary summary(Long appId, UserContext user) {
        ApplicationSummaryDto app = applications.getVisible(appId, user);
        ProductDto p = products.findById(app.productId()).orElseThrow();
        Optional<Appraisal> appraisal = underwriting.latestAppraisal(appId);
        Optional<CreditSnapshot> cs = credit.snapshot(appId);
        int level = underwriting.maxApprovedDeviationLevel(appId);
        List<Sanction> all = sanctions.findByApplicationIdOrderByIdDesc(appId);
        Map<Long, String> names = users.displayNames(all.stream().map(Sanction::getSanctionedBy).collect(Collectors.toSet()));
        Optional<Authority> mine = delegation.authorityOf(user, app.productCode());
        BigDecimal proposedAmount = appraisal.map(Appraisal::recommendedAmount).orElse(app.requestedAmount());
        Authority required = "PENDING_SANCTION".equals(app.status()) || "SANCTIONED".equals(app.status())
                ? delegation.requiredAuthority(app.productCode(), proposedAmount, level) : null;
        boolean checker = !Objects.equals(app.createdBy(), user.userId())
                && appraisal.map(a -> !Objects.equals(a.analystId(), user.userId())).orElse(true);
        boolean decider = checker && user.hasPermission("LOS_SANCTION:DECIDE");
        Optional<SanctionQuery> q = queries.findFirstByApplicationIdOrderByIdDesc(appId);
        return new SanctionViews.Summary(appId, app.status(),
                new SanctionViews.Defaults(proposedAmount, cs.map(CreditSnapshot::indicativeRoi).orElse(p.cardRate()),
                        appraisal.map(Appraisal::recommendedTenure).orElse(app.tenureMonths()), p.cardRate(),
                        cs.map(CreditSnapshot::eligibleAmount).orElse(null), app.requestedAmount(), p.minTenureMonths(),
                        p.maxTenureMonths()),
                appraisal.orElse(null), level, underwriting.approvedDeviationRules(appId),
                required == null ? null : new SanctionViews.AuthorityView(required.roleCode(), required.branchType(),
                        required.maxAmount(), required.maxDeviationLevel()),
                mine.map(a -> new SanctionViews.AuthorityView(a.roleCode(), a.branchType(), a.maxAmount(),
                        a.maxDeviationLevel())).orElse(null),
                all.stream().map(s -> new SanctionViews.SanctionView(terms(s), names.get(s.getSanctionedBy()),
                        s.getCreatedAt(), s.getRemarks())).toList(),
                q.map(x -> new SanctionViews.QueryView(x.getQueryText(), x.getRaisedAt(), x.getResponse(),
                        x.getResolutionTarget(), x.getResolvedAt())).orElse(null),
                new SanctionViews.Actions("PENDING_SANCTION".equals(app.status()) && decider,
                        "QUERY_RAISED".equals(app.status()) && user.hasPermission("LOS_QUERY:RESOLVE"),
                        "SANCTIONED".equals(app.status()) && decider));
    }

    // ------------------------------------------------------------------ internals

    /** Validates terms against product, eligibility, approved deviations and delegation; computes EMI + fee. */
    private Sanction createSanction(ApplicationSummaryDto app, Terms t, UserContext user, Long supersedesId) {
        ProductDto p = products.findById(app.productId()).orElseThrow();
        int level = underwriting.maxApprovedDeviationLevel(app.id());
        require(t.amount().compareTo(app.requestedAmount()) <= 0, "SAN-101", "Sanction cannot exceed the requested amount");
        require(t.amount().compareTo(p.minAmount()) >= 0, "SAN-101", "Below the product minimum amount");
        require(t.tenureMonths() >= p.minTenureMonths() && t.tenureMonths() <= p.maxTenureMonths(), "SAN-102",
                "Tenure must be " + p.minTenureMonths() + "-" + p.maxTenureMonths() + " months");
        BigDecimal eligible = credit.snapshot(app.id()).map(CreditSnapshot::eligibleAmount).orElse(BigDecimal.ZERO);
        require(t.amount().compareTo(eligible) <= 0 || underwriting.approvedDeviationRules(app.id())
                .contains("WITHIN_ELIGIBILITY"), "SAN-103",
                "Amount above computed eligibility (" + eligible.toPlainString() + ") needs an approved WITHIN_ELIGIBILITY deviation");
        require(t.roi().compareTo(p.cardRate()) >= 0, "SAN-104",
                "ROI below the product card rate (" + p.cardRate().toPlainString() + "%) is not allowed");
        delegation.assertCanApprove(user, app.productCode(), t.amount(), level);

        Money emi = EmiCalculator.emi(Money.of(t.amount()), new Rate(t.roi()), t.tenureMonths(),
                EmiCalculator.EmiRounding.valueOf(p.emiRounding()));
        var fee = products.findCharge(p.code(), "PROCESSING_FEE")
                .map(c -> FeeCalculator.charge(c.calcType(), c.value(), Money.of(t.amount()), c.minAmount(), c.maxAmount(),
                        c.gstApplicable(), props.gstPercent()))
                .orElse(new FeeCalculator.Fee(Money.ZERO, Money.ZERO, Money.ZERO));
        String branchCode = masters.findBranch(app.branchId()).orElseThrow().code();
        LocalDate today = businessDate.today();
        Long next = jdbc.queryForObject("""
                insert into los_application_counter (branch_code, year, last_no) values (?, ?, 1)
                on conflict (branch_code, year) do update set last_no = los_application_counter.last_no + 1
                returning last_no""", Long.class, "SAN:" + branchCode, today.getYear());
        Sanction s = Sanction.builder().applicationId(app.id())
                .sanctionNo("SAN/%s/%d/%06d".formatted(branchCode, today.getYear(), next))
                .amount(t.amount()).roi(t.roi()).tenureMonths(t.tenureMonths()).emi(emi.amount())
                .processingFee(fee.amount().amount()).feeGst(fee.gst().amount()).maxDeviationLevel(level)
                .validTill(today.plusDays(props.validityDays())).sanctionedBy(user.userId()).supersedesId(supersedesId)
                .remarks(t.remarks()).build();
        if (t.conditions() != null) {
            t.conditions().forEach(c -> s.addCondition(c.text(), c.type()));
        }
        sanctions.save(s);
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("sanctionNo", s.getSanctionNo());
        v.put("amount", s.getAmount());
        v.put("roi", s.getRoi());
        v.put("tenureMonths", s.getTenureMonths());
        v.put("emi", s.getEmi());
        v.put("processingFee", s.getProcessingFee());
        v.put("deviationLevel", level);
        audit.record(AUDIT, s.getId(), "APPROVE", null, v);
        return s;
    }

    private void publish(Sanction s, boolean resanction) {
        events.publishEvent(new ApplicationSanctionedEvent(s.getApplicationId(), s.getId(), s.getSanctionNo(),
                s.getAmount(), s.getRoi(), s.getTenureMonths(), s.getEmi(), resanction));
    }

    /** Maker-checker: neither the maker nor the appraising analyst may decide. */
    private void assertChecker(ApplicationSummaryDto app, UserContext user) {
        boolean appraiser = underwriting.latestAppraisal(app.id())
                .map(a -> Objects.equals(a.analystId(), user.userId())).orElse(false);
        if (Objects.equals(app.createdBy(), user.userId()) || appraiser) {
            throw new AccessDeniedBusinessException("SAN-107",
                    "Maker-checker: the maker or the appraising analyst cannot decide this case");
        }
    }

    private static SanctionTerms terms(Sanction s) {
        return new SanctionTerms(s.getId(), s.getSanctionNo(), s.getAmount(), s.getRoi(), s.getTenureMonths(), s.getEmi(),
                s.getProcessingFee(), s.getFeeGst(), s.getValidTill(), s.getStatus().name(),
                s.getConditions().stream().map(c -> new Condition(c.getId(), c.getConditionText(), c.getType(),
                        c.getStatus())).toList());
    }

    private ApplicationSummaryDto stage(Long appId, UserContext user, String stage) {
        ApplicationSummaryDto app = applications.getVisible(appId, user);
        require(stage.equals(app.status()), "SAN-100", "Allowed only in " + stage + " (current: " + app.status() + ")");
        return app;
    }

    private static void require(boolean ok, String code, String msg) {
        if (!ok) {
            throw new BusinessException(code, msg);
        }
    }
}
