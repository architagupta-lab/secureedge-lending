package in.secureedge.lending.los.credit.service;

import in.secureedge.lending.los.credit.config.CreditProperties;
import in.secureedge.lending.los.credit.dto.CreditViews;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import in.secureedge.lending.los.application.api.ApplicantIncome;
import in.secureedge.lending.los.application.api.ApplicationApi;
import in.secureedge.lending.los.application.api.ApplicationSummaryDto;
import in.secureedge.lending.los.credit.dto.CreditViews.ApplicantCredit;
import in.secureedge.lending.los.credit.model.BureauReportRecord;
import in.secureedge.lending.los.credit.model.Collateral;
import in.secureedge.lending.los.credit.model.Consent;
import in.secureedge.lending.los.credit.repository.BureauReportRepository;
import in.secureedge.lending.los.credit.repository.CollateralRepository;
import in.secureedge.lending.los.credit.repository.ConsentRepository;
import in.secureedge.lending.los.credit.repository.EligibilityRepository;
import in.secureedge.lending.los.credit.repository.ObligationRepository;
import in.secureedge.lending.los.credit.repository.ScoreRepository;
import in.secureedge.lending.los.credit.model.EligibilityRecord;
import in.secureedge.lending.los.credit.model.ExistingObligation;
import in.secureedge.lending.los.credit.model.ScoreRecord;
import in.secureedge.lending.los.credit.model.ScorecardEngine;
import in.secureedge.lending.los.credit.client.ScorecardLoader;
import in.secureedge.lending.platform.audit.api.AuditApi;
import in.secureedge.lending.platform.batch.api.BusinessDateService;
import in.secureedge.lending.platform.common.security.UserContext;
import in.secureedge.lending.platform.common.exception.BusinessException;
import in.secureedge.lending.platform.common.exception.NotFoundException;
import in.secureedge.lending.platform.common.finance.EligibilityCalculator;
import in.secureedge.lending.platform.common.finance.EmiCalculator;
import in.secureedge.lending.platform.common.money.Money;
import in.secureedge.lending.platform.common.money.Rate;
import in.secureedge.lending.platform.customer.api.CustomerApi;
import in.secureedge.lending.platform.customer.api.CustomerVerificationData;
import in.secureedge.lending.platform.integration.api.CreditBureauPort;
import in.secureedge.lending.platform.integration.api.CreditBureauPort.Account;
import in.secureedge.lending.platform.integration.api.CreditBureauPort.BureauReport;
import in.secureedge.lending.platform.integration.api.DocumentStoragePort;
import in.secureedge.lending.platform.product.api.ProductApi;
import in.secureedge.lending.platform.product.api.ProductDto;
import in.secureedge.lending.platform.user.api.UserApi;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.Period;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Credit assessment use-cases (LOS stage 4). */
@Service
@RequiredArgsConstructor
@EnableConfigurationProperties(CreditProperties.class)
public class CreditService implements in.secureedge.lending.los.credit.api.CreditApi {

    private static final String AUDIT = "LOS_CREDIT";
    private static final String STAGE = "CREDIT_ASSESSMENT";
    private static final String BUREAU_PULL = "BUREAU_PULL";
    /** Consent and collateral may be captured before the credit stage. */
    private static final Set<String> CAPTURE_STAGES = Set.of("DRAFT", "KYC_PENDING", "KYC_VERIFIED", "DOCS_PENDING",
            STAGE);

    private final ApplicationApi applications;
    private final CustomerApi customers;
    private final ProductApi products;
    private final UserApi users;
    private final CreditBureauPort bureau;
    private final DocumentStoragePort storage;
    private final BusinessDateService businessDate;
    private final AuditApi audit;
    private final ConsentRepository consents;
    private final BureauReportRepository reports;
    private final ObligationRepository obligations;
    private final CollateralRepository collaterals;
    private final EligibilityRepository eligibilities;
    private final ScoreRepository scores;
    private final ScorecardLoader scorecards;
    private final in.secureedge.lending.platform.rules.api.RulesApi rules;
    private final in.secureedge.lending.los.kyc.api.KycApi kyc;
    private final CreditProperties props;
    private final ObjectMapper json;
    private final in.secureedge.lending.platform.privacy.api.PrivacyApi privacy;

    /** Parsed report kept in los_bureau_report.summary. */
    public record BureauSummary(List<Account> accounts, int enquiries6m, int maxDpd12m, BigDecimal activeEmiTotal,
            boolean adverse) {
    }

    // ------------------------------------------------------------------ commands

    @Transactional
    public void recordConsent(Long appId, Long applicantId, String mode, String reference, UserContext user) {
        ApplicationSummaryDto app = applications.getVisible(appId, user);
        require(CAPTURE_STAGES.contains(app.status()), "CRD-100", "Consent cannot be recorded at stage " + app.status());
        ApplicantIncome a = income(appId, applicantId);
        Consent c = consents.save(new Consent(appId, applicantId, BUREAU_PULL, mode, reference, user.userId(),
                Instant.now()));
        audit.record(AUDIT, c.getId(), "CONSENT_BUREAU_PULL", null,
                Map.of("applicationId", appId, "applicantId", applicantId, "mode", mode));
        // DPDP consent register (one place for every consent, with withdrawal)
        privacy.recordConsent(a.customerId(), BUREAU_PULL, mode, reference, appId, "LOS", user.userId());
    }

    /**
     * Bureau pull for one applicant. Blocked without consent (DPDP). Reuses a valid report for the same
     * customer from any application instead of paying for a new pull (Blueprint 4.4).
     */
    @Transactional
    public void pullBureau(Long appId, Long applicantId, UserContext user) {
        ApplicationSummaryDto app = stage(appId, user);
        ApplicantIncome a = income(appId, applicantId);
        require(consents.existsByApplicationIdAndApplicantIdAndPurpose(appId, applicantId, BUREAU_PULL), "CRD-101",
                "Record the customer's consent before pulling the bureau report");
        require(!privacy.isWithdrawn(a.customerId(), BUREAU_PULL), "CRD-109",
                "The customer withdrew consent for the credit report: record a new consent before pulling it");
        LocalDate today = businessDate.today();

        Optional<BureauReportRecord> reusable = reports.findReusable(a.customerId(), today);
        BureauReportRecord saved;
        if (reusable.isPresent()) {
            BureauReportRecord o = reusable.get();
            saved = reports.save(BureauReportRecord.builder().applicationId(appId).applicantId(applicantId)
                    .customerId(a.customerId()).bureau(o.getBureau()).outcome(o.getOutcome()).score(o.getScore())
                    .pulledOn(o.getPulledOn()).validTill(o.getValidTill()).reportStorageKey(o.getReportStorageKey())
                    .summary(o.getSummary()).reusedFromId(o.getId()).vendorRef(o.getVendorRef())
                    .message("Reused report pulled on " + o.getPulledOn()).build());
        } else {
            CustomerVerificationData p = customers.findForVerification(a.customerId()).orElseThrow();
            BureauReport r = bureau.pullConsumerReport(new CreditBureauPort.BureauRequest(p.name(), p.dob(), p.pan(),
                    p.mobile(), app.applicationNo() + "/" + applicantId + "/BUREAU"));
            boolean ok = !"ERROR".equals(r.outcome());
            saved = reports.save(BureauReportRecord.builder().applicationId(appId).applicantId(applicantId)
                    .customerId(a.customerId()).bureau(r.bureau()).outcome(r.outcome()).score(r.score())
                    .pulledOn(today).validTill(ok ? today.plusDays(props.bureauValidityDays()) : null)
                    .reportStorageKey(ok && r.rawJson() != null ? storage.put(r.rawJson().getBytes(StandardCharsets.UTF_8)) : null)
                    .summary(ok ? write(summarize(r)) : null).vendorRef(r.vendorRef()).intLogId(r.apiLogId())
                    .message(r.message()).build());
        }
        if (saved.isUsable()) {
            obligations.deleteByApplicationIdAndApplicantIdAndSource(appId, applicantId, "BUREAU");
            obligations.flush();
            for (Account acc : read(saved.getSummary()).accounts()) {
                if ("ACTIVE".equals(acc.status()) && acc.emi().signum() > 0) {
                    obligations.save(new ExistingObligation(appId, applicantId, saved.getId(), acc.lender(),
                            acc.loanType(), acc.emi(), acc.outstanding(), "BUREAU"));
                }
            }
        }
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("applicationId", appId);
        v.put("applicantId", applicantId);
        v.put("outcome", saved.getOutcome());
        v.put("score", saved.getScore());
        v.put("reusedFromId", saved.getReusedFromId());
        audit.record(AUDIT, saved.getId(), "BUREAU_PULL", null, v);
    }

    /**
     * An EMI the customer pays that the bureau does not show (informal / co-operative / employer loan, a loan too new for
     * the bureau). Counted in FOIR like a bureau EMI; it survives a bureau re-pull, can be excluded with a reason like any
     * other, and is never deleted (audit). Changes the inputs, so the assessment must be run again.
     */
    @Transactional
    public Long declareObligation(Long appId, Long applicantId, String lender, String loanType, BigDecimal emi,
            BigDecimal outstanding, String remarks, UserContext user) {
        stage(appId, user);
        income(appId, applicantId);
        if (emi == null || emi.signum() <= 0) {
            throw new BusinessException("CRD-108", "The EMI must be more than zero");
        }
        require(outstanding == null || outstanding.signum() >= 0, "CRD-108", "The outstanding amount cannot be negative");
        ExistingObligation o = obligations.save(new ExistingObligation(appId, applicantId, null, lender.trim(),
                loanType.trim(), emi.setScale(2, java.math.RoundingMode.HALF_UP),
                (outstanding == null ? BigDecimal.ZERO : outstanding).setScale(2, java.math.RoundingMode.HALF_UP), "DECLARED"));
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("applicationId", appId);
        v.put("applicantId", applicantId);
        v.put("lender", o.getLender());
        v.put("loanType", o.getLoanType());
        v.put("emi", o.getEmi());
        v.put("outstanding", o.getOutstanding());
        v.put("remarks", remarks == null ? "" : remarks.trim());
        audit.record(AUDIT, o.getId(), "OBLIGATION_DECLARE", null, v);
        return o.getId();
    }

    @Transactional
    public void setObligationConsidered(Long appId, Long obligationId, boolean considered, String reason,
            UserContext user) {
        stage(appId, user);
        ExistingObligation o = obligations.findById(obligationId).filter(x -> x.getApplicationId().equals(appId))
                .orElseThrow(() -> new NotFoundException("CRD-404", "Obligation not found"));
        require(considered || (reason != null && reason.trim().length() >= 5), "CRD-102",
                "Give a reason (min 5 characters) to exclude an obligation, e.g. loan closing this month with proof");
        boolean before = o.isConsidered();
        if (considered) {
            o.include();
        } else {
            o.exclude(reason.trim());
        }
        audit.record(AUDIT, o.getId(), considered ? "OBLIGATION_INCLUDE" : "OBLIGATION_EXCLUDE",
                Map.of("considered", before), Map.of("considered", considered, "reason", reason == null ? "" : reason));
    }

    @Transactional
    public void addCollateral(Long appId, String type, String description, BigDecimal value, LocalDate valuationDate,
            String valuer, UserContext user) {
        ApplicationSummaryDto app = applications.getVisible(appId, user);
        require(CAPTURE_STAGES.contains(app.status()), "CRD-100", "Collateral cannot be added at stage " + app.status());
        require(!valuationDate.isAfter(businessDate.today()), "CRD-103", "Valuation date cannot be in the future");
        Collateral c = collaterals.save(new Collateral(appId, type, description, value, valuationDate, valuer));
        audit.record(AUDIT, c.getId(), "COLLATERAL_ADD", null,
                Map.of("applicationId", appId, "type", type, "marketValue", value));
    }

    /** POST /eligibility: eligibility + scorecard on the current inputs (Blueprint 9.2). */
    @Transactional
    public void assess(Long appId, UserContext user) {
        ApplicationSummaryDto app = stage(appId, user);
        Inputs in = inputs(app);
        require(in.blockers().isEmpty(), "CRD-104", String.join("; ", in.blockers()));
        ProductDto p = in.product();
        LocalDate today = businessDate.today();
        Rate rate = new Rate(p.cardRate());

        var e = EligibilityCalculator.calculate(new EligibilityCalculator.Input(Money.of(in.netIncome()),
                Money.of(in.existingEmis()), p.maxFoir(), rate, app.tenureMonths(), Money.of(app.requestedAmount()),
                Money.of(p.maxAmount()), p.secured(), in.collateralValue() == null ? null : Money.of(in.collateralValue()),
                p.maxLtv(), EmiCalculator.EmiRounding.valueOf(p.emiRounding())));
        Map<String, Object> snap = new LinkedHashMap<>();
        snap.put("inputs", Map.of("netMonthlyIncome", in.netIncome(), "existingEmis", in.existingEmis(),
                "maxFoir", p.maxFoir(), "rate", p.cardRate(), "tenureMonths", app.tenureMonths(),
                "requestedAmount", app.requestedAmount(), "productMaxAmount", p.maxAmount(),
                "collateralValue", in.collateralValue() == null ? "" : in.collateralValue(),
                "maxLtv", p.maxLtv() == null ? "" : p.maxLtv()));
        snap.put("result", e);
        EligibilityRecord er = eligibilities.save(EligibilityRecord.builder().applicationId(appId)
                .netIncome(in.netIncome()).existingEmis(in.existingEmis()).rate(p.cardRate()).foir(e.foir())
                .ltv(e.ltv()).eligibleAmount(e.eligibleAmount().amount()).computedEmi(e.eligibleEmi().amount())
                .limitedBy(e.limitedBy()).businessDate(today).calcSnapshot(write(snap)).build());

        Map<String, BigDecimal> values = new HashMap<>();
        values.put("BUREAU_SCORE", in.primaryScore() == null ? null : BigDecimal.valueOf(in.primaryScore()));
        values.put("AGE", BigDecimal.valueOf(in.primaryAge()));
        values.put("FOIR_PCT", e.foir().movePointRight(2));
        values.put("MAX_DPD_12M", BigDecimal.valueOf(in.maxDpd()));
        values.put("ENQUIRIES_6M", BigDecimal.valueOf(in.primaryEnquiries()));
        ScorecardEngine.Result sr = ScorecardEngine.evaluate(scorecards.load(p.code(), today), values);
        ScoreRecord score = scores.save(new ScoreRecord(appId, er.getId(), sr, write(sr.breakdown())));

        Map<String, Object> v = new LinkedHashMap<>();
        v.put("eligibleAmount", e.eligibleAmount().amount());
        v.put("foir", e.foir());
        v.put("limitedBy", e.limitedBy());
        v.put("scorecard", sr.scorecardCode() + " v" + sr.version());
        v.put("total", sr.total());
        v.put("grade", sr.grade());
        v.put("decision", sr.decision());
        audit.record(AUDIT, score.getId(), "ASSESS", null, v);
    }

    /**
     * Hand-off: CREDIT_ASSESSMENT -> UNDERWRITING, or REJECTED (reason SCORECARD_REJECT) when the grade is
     * in the auto-reject band (Blueprint 10.7: "the grade decides auto-reject").
     *
     * @return the resulting application status
     */
    @Transactional
    public String complete(Long appId, String remarks, UserContext user) {
        ApplicationSummaryDto app = stage(appId, user);
        ScoreRecord s = scores.findFirstByApplicationIdOrderByIdDesc(appId)
                .orElseThrow(() -> new BusinessException("CRD-105", "Run the eligibility and scorecard first"));
        require(!isStale(appId), "CRD-106", "Inputs changed after the last assessment; run it again");
        // Hard-reject policy rules (Blueprint 4.3: CREDIT_ASSESSMENT -> REJECTED when a hard-reject rule fails).
        Map<String, Object> ctx = policyContext(appId).orElseThrow();
        List<in.secureedge.lending.platform.rules.api.RulesApi.RuleOutcome> hard = rules
                .evaluate(app.productCode(), businessDate.today(), ctx).stream()
                .filter(o -> "HARD_REJECT".equals(o.severity()) && o.failed()).toList();
        if (!hard.isEmpty()) {
            var first = hard.get(0);
            audit.record(AUDIT, appId, "HARD_REJECT", null, Map.of("rules", hard.stream()
                    .map(o -> o.ruleCode() + " v" + o.version() + " [" + o.actual() + "]").toList()));
            applications.reject(appId, first.rejectReasonCode(), "Policy " + hard.stream()
                    .map(o -> o.ruleCode() + " (" + o.actual() + ")").collect(Collectors.joining(", ")), user);
            return "REJECTED";
        }
        if ("AUTO_REJECT".equals(s.getDecision())) {
            applications.reject(appId, "SCORECARD_REJECT", "Scorecard " + s.getScorecardCode() + " v"
                    + s.getScorecardVersion() + ": grade " + s.getGrade() + " (" + s.getTotalScore() + ")", user);
            return "REJECTED";
        }
        applications.completeCreditAssessment(appId, user, remarks);
        return "UNDERWRITING";
    }

    // ------------------------------------------------------------------ CreditApi

    @Override
    @Transactional(readOnly = true)
    public Optional<Map<String, Object>> policyContext(Long appId) {
        Optional<EligibilityRecord> el = eligibilities.findFirstByApplicationIdOrderByIdDesc(appId);
        Optional<ScoreRecord> sc = scores.findFirstByApplicationIdOrderByIdDesc(appId);
        if (el.isEmpty() || sc.isEmpty()) {
            return Optional.empty();
        }
        ApplicationSummaryDto app = applications.findSummary(appId).orElseThrow();
        Inputs in = inputs(app);
        ProductDto p = in.product();
        BigDecimal tenureYears = BigDecimal.valueOf(app.tenureMonths()).divide(BigDecimal.valueOf(12), 2,
                java.math.RoundingMode.HALF_UP);
        boolean adverse = reports.findByApplicationIdOrderByIdDesc(appId).stream()
                .filter(BureauReportRecord::isUsable).map(r -> read(r.getSummary())).anyMatch(BureauSummary::adverse);
        Map<String, Object> c = new HashMap<>();
        c.put("requestedAmount", app.requestedAmount());
        c.put("tenureMonths", BigDecimal.valueOf(app.tenureMonths()));
        c.put("tenureYears", tenureYears);
        c.put("applicantAge", BigDecimal.valueOf(in.primaryAge()));
        c.put("ageAtMaturity", BigDecimal.valueOf(in.primaryAge()).add(tenureYears));
        c.put("bureauScore", in.primaryScore());
        c.put("maxDpd12m", BigDecimal.valueOf(in.maxDpd()));
        c.put("enquiries6m", BigDecimal.valueOf(in.primaryEnquiries()));
        c.put("adverseHistory", adverse);
        c.put("foirPct", el.get().getFoir().movePointRight(2));
        c.put("maxFoirPct", p.maxFoir().movePointRight(2));
        c.put("ltvPct", el.get().getLtv() == null ? null : el.get().getLtv().movePointRight(2));
        c.put("maxLtvPct", p.maxLtv() == null ? null : p.maxLtv().movePointRight(2));
        c.put("eligibleAmount", el.get().getEligibleAmount());
        c.put("monthlyIncome", in.netIncome());
        c.put("scoreTotal", sc.get().getTotalScore());
        c.put("secured", p.secured());
        c.put("kycOverridden", kyc.hasOverrides(appId));
        c.put("coApplicants", BigDecimal.valueOf(applications.incomes(appId).size() - 1L));
        return Optional.of(c);
    }

    @Override
    @Transactional(readOnly = true)
    public BigDecimal collateralValue(Long appId) {
        return collaterals.findByApplicationIdOrderByIdAsc(appId).stream().map(Collateral::getMarketValue)
                .reduce(BigDecimal::add).orElse(null);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<CreditSnapshot> snapshot(Long appId) {
        Optional<EligibilityRecord> el = eligibilities.findFirstByApplicationIdOrderByIdDesc(appId);
        Optional<ScoreRecord> sc = scores.findFirstByApplicationIdOrderByIdDesc(appId);
        if (el.isEmpty() || sc.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new CreditSnapshot(el.get().getEligibleAmount(), el.get().getFoir().movePointRight(2),
                sc.get().getGrade(), sc.get().getTotalScore(), sc.get().getRoiPremium(), el.get().getRate(),
                el.get().getRate().add(sc.get().getRoiPremium())));
    }

    // ------------------------------------------------------------------ query

    @Transactional(readOnly = true)
    public CreditViews.Summary summary(Long appId, UserContext user) {
        ApplicationSummaryDto app = applications.getVisible(appId, user);
        Inputs in = inputs(app);
        ProductDto p = in.product();
        List<BureauReportRecord> allReports = reports.findByApplicationIdOrderByIdDesc(appId);
        List<Consent> allConsents = consents.findByApplicationIdOrderByIdDesc(appId);
        Map<Long, String> names = users.displayNames(allConsents.stream().map(Consent::getCapturedBy)
                .filter(Objects::nonNull).collect(Collectors.toSet()));

        List<ApplicantCredit> applicants = new ArrayList<>();
        for (ApplicantIncome a : applications.incomes(appId)) {
            Consent c = allConsents.stream().filter(x -> x.getApplicantId().equals(a.applicantId())).findFirst().orElse(null);
            BureauReportRecord r = allReports.stream().filter(x -> x.getApplicantId().equals(a.applicantId())).findFirst()
                    .orElse(null);
            applicants.add(new ApplicantCredit(a.applicantId(), a.name(), a.role(), a.incomeConsidered(),
                    a.employmentType(), a.monthlyIncome(),
                    c == null ? null : new CreditViews.ConsentView(c.getMode(), c.getReference(), c.getCapturedAt(),
                            names.get(c.getCapturedBy())),
                    r == null ? null : new CreditViews.Bureau(r.getId(), r.getBureau(), r.getOutcome(), r.getScore(),
                            r.getPulledOn(), r.getValidTill(), r.getReusedFromId() != null, r.getMessage(),
                            r.getSummary() == null ? null : tree(r.getSummary()))));
        }
        var obls = obligations.findByApplicationIdOrderByIdAsc(appId).stream()
                .map(o -> new CreditViews.Obligation(o.getId(), o.getApplicantId(), o.getLender(), o.getLoanType(),
                        o.getEmi(), o.getOutstanding(), o.getSource(), o.isConsidered(), o.getExclusionReason()))
                .toList();
        var cols = collaterals.findByApplicationIdOrderByIdAsc(appId).stream()
                .map(c -> new CreditViews.CollateralView(c.getId(), c.getType(), c.getDescription(), c.getMarketValue(),
                        c.getValuationDate(), c.getValuer()))
                .toList();
        JsonNode eligibility = eligibilities.findFirstByApplicationIdOrderByIdDesc(appId)
                .map(e -> tree(e.getCalcSnapshot())).orElse(null);
        CreditViews.Score score = scores.findFirstByApplicationIdOrderByIdDesc(appId)
                .map(s -> new CreditViews.Score(s.getScorecardCode(), s.getScorecardVersion(), s.getTotalScore(),
                        s.getGrade(), s.getDecision(), s.getRoiPremium(), tree(s.getBreakdown()), s.getCreatedAt()))
                .orElse(null);
        boolean stage = STAGE.equals(app.status());
        boolean stale = score != null && isStale(appId);
        var actions = new CreditViews.Actions(
                CAPTURE_STAGES.contains(app.status()) && user.hasPermission("LOS_CREDIT:CONSENT"),
                stage && user.hasPermission("LOS_CREDIT:BUREAU"),
                stage && user.hasPermission("LOS_CREDIT:BUREAU"),
                CAPTURE_STAGES.contains(app.status()) && user.hasPermission("LOS_CREDIT:COLLATERAL"),
                stage && in.blockers().isEmpty() && user.hasPermission("LOS_CREDIT:ASSESS"),
                stage && score != null && !stale && user.hasPermission("LOS_CREDIT:COMPLETE"));
        return new CreditViews.Summary(appId, app.status(), stage,
                new CreditViews.ProductTerms(p.code(), p.secured(), p.cardRate(), p.maxFoir(), p.maxLtv(), p.minAmount(),
                        p.maxAmount()),
                app.requestedAmount(), app.tenureMonths(), applicants, obls, cols, eligibility, score,
                score == null ? null : p.cardRate().add(score.roiPremium()), stale, in.blockers(), actions);
    }

    // ------------------------------------------------------------------ internals

    private record Inputs(ProductDto product, BigDecimal netIncome, BigDecimal existingEmis, BigDecimal collateralValue,
            Integer primaryScore, int primaryAge, int primaryEnquiries, int maxDpd, List<String> blockers) {
    }

    /** Gathers eligibility/scorecard inputs and lists what is missing (shown in the UI as blockers). */
    private Inputs inputs(ApplicationSummaryDto app) {
        ProductDto p = products.findById(app.productId()).orElseThrow();
        List<String> blockers = new ArrayList<>();
        List<ApplicantIncome> people = applications.incomes(app.id());
        Map<Long, BureauReportRecord> latest = new HashMap<>();
        for (BureauReportRecord r : reports.findByApplicationIdOrderByIdDesc(app.id())) {
            latest.putIfAbsent(r.getApplicantId(), r);
        }
        BigDecimal income = BigDecimal.ZERO;
        Set<Long> incomeApplicants = new java.util.HashSet<>();
        int maxDpd = 0;
        Integer primaryScore = null;
        int primaryEnquiries = 0;
        int primaryAge = 0;
        for (ApplicantIncome a : people) {
            boolean counts = "PRIMARY".equals(a.role()) || a.incomeConsidered();
            BureauReportRecord r = latest.get(a.applicantId());
            if (counts && (r == null || !r.isUsable())) {
                blockers.add("Bureau report needed for " + a.name());
            }
            if (a.incomeConsidered() && a.monthlyIncome() != null) {
                income = income.add(a.monthlyIncome());
                incomeApplicants.add(a.applicantId());
            }
            if (r != null && r.isUsable() && counts) {
                BureauSummary s = read(r.getSummary());
                maxDpd = Math.max(maxDpd, s.maxDpd12m());
                if ("PRIMARY".equals(a.role())) {
                    primaryScore = r.getScore();
                    primaryEnquiries = s.enquiries6m();
                }
            }
            if ("PRIMARY".equals(a.role())) {
                LocalDate dob = customers.findById(a.customerId()).map(c -> c.dob()).orElse(null);
                primaryAge = dob == null ? 0 : Period.between(dob, businessDate.today()).getYears();
            }
        }
        if (income.signum() <= 0) {
            blockers.add("No income considered");
        }
        BigDecimal existing = obligations.findByApplicationIdOrderByIdAsc(app.id()).stream()
                .filter(o -> o.isConsidered() && incomeApplicants.contains(o.getApplicantId()))
                .map(ExistingObligation::getEmi).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal collateral = collaterals.findByApplicationIdOrderByIdAsc(app.id()).stream()
                .map(Collateral::getMarketValue).reduce(BigDecimal::add).orElse(null);
        if (p.secured() && collateral == null) {
            blockers.add("Collateral with valuation needed for a secured product");
        }
        return new Inputs(p, income, existing, collateral, primaryScore, primaryAge, primaryEnquiries, maxDpd, blockers);
    }

    /** True when bureau, obligations or collateral changed after the latest assessment. */
    private boolean isStale(Long appId) {
        Instant assessedAt = eligibilities.findFirstByApplicationIdOrderByIdDesc(appId)
                .map(EligibilityRecord::getCreatedAt).orElse(Instant.MIN);
        Stream<Instant> changes = Stream.of(
                reports.findByApplicationIdOrderByIdDesc(appId).stream().map(BureauReportRecord::getCreatedAt),
                obligations.findByApplicationIdOrderByIdAsc(appId).stream()
                        .map(o -> o.getUpdatedAt() == null ? o.getCreatedAt() : o.getUpdatedAt()),
                collaterals.findByApplicationIdOrderByIdAsc(appId).stream().map(Collateral::getCreatedAt))
                .flatMap(s -> s);
        return changes.filter(Objects::nonNull).anyMatch(t -> t.isAfter(assessedAt));
    }

    private static BureauSummary summarize(BureauReport r) {
        List<Account> accounts = r.accounts() == null ? List.of() : r.accounts();
        int maxDpd = accounts.stream().mapToInt(Account::maxDpdLast12Months).max().orElse(0);
        // DPD in the last 12 months counts only for accounts that are not long closed / settled history
        maxDpd = accounts.stream().filter(a -> !"SETTLED".equals(a.status()) && !"WRITTEN_OFF".equals(a.status()))
                .mapToInt(Account::maxDpdLast12Months).max().orElse(0);
        BigDecimal emi = accounts.stream().filter(a -> "ACTIVE".equals(a.status())).map(Account::emi)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        boolean adverse = accounts.stream().anyMatch(a -> "SETTLED".equals(a.status()) || "WRITTEN_OFF".equals(a.status()));
        return new BureauSummary(accounts.stream().sorted(Comparator.comparing(Account::status)).toList(),
                r.enquiriesLast6Months(), maxDpd, emi, adverse);
    }

    private ApplicationSummaryDto stage(Long appId, UserContext user) {
        ApplicationSummaryDto app = applications.getVisible(appId, user);
        require(STAGE.equals(app.status()), "CRD-100",
                "Allowed only in credit assessment (current: " + app.status() + ")");
        return app;
    }

    private ApplicantIncome income(Long appId, Long applicantId) {
        return applications.incomes(appId).stream().filter(x -> x.applicantId().equals(applicantId)).findFirst()
                .orElseThrow(() -> new BusinessException("CRD-107", "Applicant is not on this application"));
    }

    private static void require(boolean ok, String code, String message) {
        if (!ok) {
            throw new BusinessException(code, message);
        }
    }

    private String write(Object o) {
        try {
            return json.writeValueAsString(o);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private BureauSummary read(String s) {
        try {
            return json.readValue(s, BureauSummary.class);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private JsonNode tree(String s) {
        try {
            return json.readTree(s);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }
}
