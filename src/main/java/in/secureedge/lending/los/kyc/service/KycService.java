package in.secureedge.lending.los.kyc.service;

import in.secureedge.lending.los.kyc.config.KycProperties;
import in.secureedge.lending.los.kyc.dto.KycViews;

import in.secureedge.lending.los.application.api.ApplicantRef;
import in.secureedge.lending.los.application.api.ApplicationApi;
import in.secureedge.lending.los.application.api.ApplicationSummaryDto;
import in.secureedge.lending.los.kyc.api.KycApi;
import in.secureedge.lending.los.kyc.api.VerifiedBankAccount;
import in.secureedge.lending.los.kyc.dto.KycViews.ApplicantKyc;
import in.secureedge.lending.los.kyc.dto.KycViews.Attempt;
import in.secureedge.lending.los.kyc.dto.KycViews.CheckRow;
import in.secureedge.lending.los.kyc.enums.CheckType;
import in.secureedge.lending.los.kyc.enums.KycOutcome;
import in.secureedge.lending.los.kyc.model.KycRequirement;
import in.secureedge.lending.los.kyc.repository.KycRequirementRepository;
import in.secureedge.lending.los.kyc.model.KycVerification;
import in.secureedge.lending.los.kyc.repository.KycVerificationRepository;
import in.secureedge.lending.los.kyc.model.NameMatcher;
import in.secureedge.lending.platform.audit.api.AuditApi;
import in.secureedge.lending.platform.common.security.UserContext;
import in.secureedge.lending.platform.common.util.Masking;
import in.secureedge.lending.platform.common.exception.BusinessException;
import in.secureedge.lending.platform.common.exception.NotFoundException;
import in.secureedge.lending.platform.customer.api.CustomerApi;
import in.secureedge.lending.platform.customer.api.CustomerVerificationData;
import in.secureedge.lending.platform.integration.api.CheckResult;
import in.secureedge.lending.platform.integration.api.IdentityVerificationPort;
import in.secureedge.lending.platform.integration.api.VerificationStatus;
import in.secureedge.lending.platform.user.api.UserApi;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * KYC use-cases: run a check, officer decision (maker-checker), complete KYC, reject.
 *
 * <p>Provider calls run inside the transaction but are logged separately (int_api_log commits even
 * if this transaction rolls back). External verification calls are read-only queries, so they do
 * not go through the outbox (that is for side-effect calls such as CBS postings).
 */
@Service
@RequiredArgsConstructor
@EnableConfigurationProperties({KycProperties.class, in.secureedge.lending.los.kyc.config.CkycProperties.class,
        in.secureedge.lending.los.kyc.config.FrmsProperties.class})
public class KycService implements KycApi {

    private static final String AUDIT_ENTITY = "LOS_KYC";
    private static final String KYC_PENDING = "KYC_PENDING";

    private final KycVerificationRepository verifications;
    private final KycRequirementRepository requirements;
    private final ApplicationApi applications;
    private final CustomerApi customers;
    private final IdentityVerificationPort verifyEdge;
    private final UserApi users;
    private final AuditApi audit;
    private final KycProperties props;
    private final in.secureedge.lending.platform.workflow.api.MakerCheckerApi makerChecker;
    private final in.secureedge.lending.platform.masters.api.MastersApi masters;
    private final in.secureedge.lending.platform.integration.api.CkycPort ckyc;
    private final in.secureedge.lending.los.kyc.repository.CkycRecordRepository ckycRecords;
    private final in.secureedge.lending.los.kyc.config.CkycProperties ckycProps;
    private final in.secureedge.lending.platform.integration.api.FrmsPort frms;
    private final in.secureedge.lending.los.kyc.config.FrmsProperties frmsProps;

    /** Largest cheque image accepted (task 41). */
    static final int MAX_CHEQUE_BYTES = 5 * 1024 * 1024;

    /** Bank details for PENNY_DROP; ignored for other checks. Holds a raw account number - do not log. */
    public record BankDetails(String accountNumber, String ifsc) {
        @Override
        public String toString() {
            return "BankDetails[masked]";
        }
    }

    // ------------------------------------------------------------------ commands

    @Transactional
    public Long runCheck(Long applicationId, Long applicantId, CheckType type, BankDetails bank, UserContext user) {
        ApplicationSummaryDto app = applications.getVisible(applicationId, user);
        assertKycStage(app);
        return run(app, applicant(applicationId, applicantId), type, bank, user.userId());
    }

    /**
     * Task 41: reads the account number, IFSC and holder name from a cheque image (Verify Edge) and scores the holder name
     * against the applicant. The image is passed to the vendor and not kept; the account and IFSC read are stored (account encrypted).
     */
    @Transactional
    public Long runChequeOcr(Long applicationId, Long applicantId, byte[] image, UserContext user) {
        ApplicationSummaryDto app = applications.getVisible(applicationId, user);
        assertKycStage(app);
        ChequeImage cheque = ChequeImage.of(image);
        return run(app, applicant(applicationId, applicantId), CheckType.CHEQUE_OCR, null, cheque, user.userId());
    }

    /**
     * A validated cheque photo: JPEG, PNG or WEBP by its first bytes, at most {@link #MAX_CHEQUE_BYTES} - what Verify Edge
     * cheque OCR accepts. A PDF is refused here (the vendor rejects it and each call is billed).
     */
    record ChequeImage(byte[] content, String contentType) {
        static ChequeImage of(byte[] b) {
            if (b == null || b.length < 4 || b.length > MAX_CHEQUE_BYTES) {
                throw new BusinessException(KycErrors.CHEQUE_FILE, "The cheque file is missing, empty or larger than 5 MB");
            }
            String type;
            if (b[0] == '%' && b[1] == 'P' && b[2] == 'D' && b[3] == 'F') {
                throw new BusinessException(KycErrors.CHEQUE_FILE,
                        "Cheque OCR reads photos only: upload the cheque as a JPEG, PNG or WEBP image, not a PDF");
            } else if ((b[0] & 0xFF) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G') {
                type = "image/png";
            } else if ((b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xD8 && (b[2] & 0xFF) == 0xFF) {
                type = "image/jpeg";
            } else if (b.length >= 12 && b[0] == 'R' && b[1] == 'I' && b[2] == 'F' && b[3] == 'F'
                    && b[8] == 'W' && b[9] == 'E' && b[10] == 'B' && b[11] == 'P') {
                type = "image/webp";
            } else {
                throw new BusinessException(KycErrors.CHEQUE_FILE, "The cheque must be a JPEG, PNG or WEBP image");
            }
            return new ChequeImage(b, type);
        }
    }

    /**
     * Runs PAN for every applicant right after submission (called by the event listener, as SYSTEM), and the CKYC search
     * (task 40, {@code secureedge.kyc.ckyc.auto-search}) for applicants that have a PAN.
     */
    @Transactional
    public void runInitialChecks(Long applicationId) {
        ApplicationSummaryDto app = applications.findSummary(applicationId)
                .orElseThrow(() -> new NotFoundException(KycErrors.NOT_FOUND, "Application not found"));
        if (!KYC_PENDING.equals(app.status())) {
            return;
        }
        for (ApplicantRef a : applications.applicants(applicationId)) {
            run(app, a, CheckType.PAN, null, null);
            if (Boolean.TRUE.equals(ckycProps.autoSearch()) && customers.findForVerification(a.customerId())
                    .map(p -> p.pan() != null && !p.pan().isBlank()).orElse(false)) {
                run(app, a, CheckType.CKYC, null, null);
            }
            if (frmsProps.autoScreen()) {
                run(app, a, CheckType.FRMS, null, null);
            }
        }
    }

    @Transactional
    public void decide(Long applicationId, Long verificationId, KycVerification.Decision decision, String remarks,
            UserContext user) {
        ApplicationSummaryDto app = applications.getVisible(applicationId, user);
        assertKycStage(app);
        makerChecker.requireDifferentUser(app.createdBy(), user.userId(), KycErrors.MAKER_CHECKER,
                "Maker-checker: the user who created the application cannot override its KYC results");
        KycVerification v = verifications.findById(verificationId)
                .filter(x -> x.getApplicationId().equals(applicationId))
                .orElseThrow(() -> new NotFoundException(KycErrors.NOT_FOUND, "Verification not found"));
        if (!v.isOverridable()) {
            throw new BusinessException(KycErrors.NOT_OVERRIDABLE,
                    "This result cannot be overridden; re-run the check instead");
        }
        v.decide(decision, user.userId(), remarks, Instant.now());
        audit.record(AUDIT_ENTITY, v.getId(), "DECIDE_" + decision.name(),
                Map.of("outcome", v.getOutcome().name()),
                Map.of("decision", decision.name(), "checkType", v.getCheckType().name(),
                        "applicationId", applicationId, "remarks", remarks == null ? "" : remarks));
    }

    @Transactional
    public void complete(Long applicationId, String remarks, UserContext user) {
        ApplicationSummaryDto app = applications.getVisible(applicationId, user);
        assertKycStage(app);
        KycViews.Summary s = summarize(app, user);
        if (!s.allRequiredPassed()) {
            List<String> missing = s.applicants().stream().flatMap(a -> a.checks().stream()
                            .filter(c -> (c.required() || "FRMS".equals(c.checkType())) && !"PASSED".equals(c.state())
                                    && !("NOT_RUN".equals(c.state()) && !c.required()))
                            .map(c -> a.name() + ": " + c.checkType()))
                    .toList();
            throw new BusinessException(KycErrors.INCOMPLETE, "Required checks not passed: " + String.join(", ", missing));
        }
        applications.completeKyc(applicationId, user, remarks);
    }

    @Transactional
    public void reject(Long applicationId, String reasonCode, String remarks, UserContext user) {
        ApplicationSummaryDto app = applications.getVisible(applicationId, user);
        assertKycStage(app);
        applications.reject(applicationId, reasonCode, remarks, user);
    }

    // ------------------------------------------------------------------ queries

    @Transactional(readOnly = true)
    public KycViews.Summary summary(Long applicationId, UserContext user) {
        return summarize(applications.getVisible(applicationId, user), user);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<VerifiedBankAccount> verifiedBankAccount(Long applicationId) {
        Map<Long, ApplicantRef> byId = applications.applicants(applicationId).stream()
                .collect(Collectors.toMap(ApplicantRef::applicantId, a -> a));
        return verifications.findByApplicationIdOrderByIdDesc(applicationId).stream()
                .filter(v -> v.getCheckType() == CheckType.PENNY_DROP && v.isEffectivelyPassed())
                .filter(v -> "PRIMARY".equals(byId.get(v.getApplicantId()).role()))
                .findFirst()
                .map(v -> new VerifiedBankAccount(v.getApplicantId(), v.getAccountNumber(), v.getIfsc(),
                        v.getNameReturned()));
    }

    @Override
    @Transactional(readOnly = true)
    public boolean hasOverrides(Long applicationId) {
        return verifications.findByApplicationIdOrderByIdDesc(applicationId).stream()
                .anyMatch(v -> v.getDecision() == KycVerification.Decision.ACCEPTED);
    }

    // ------------------------------------------------------------------ internals

    private Long run(ApplicationSummaryDto app, ApplicantRef applicant, CheckType type, BankDetails bank, Long userId) {
        return run(app, applicant, type, bank, null, userId);
    }

    private Long run(ApplicationSummaryDto app, ApplicantRef applicant, CheckType type, BankDetails bank, ChequeImage cheque,
            Long userId) {
        CustomerVerificationData person = customers.findForVerification(applicant.customerId())
                .orElseThrow(() -> new IllegalStateException("Customer missing for applicant " + applicant.applicantId()));
        String ref = app.applicationNo() + "/" + applicant.applicantId() + "/" + type;
        in.secureedge.lending.platform.integration.api.CkycPort.SearchResult ckycHit = null;
        IdentityVerificationPort.ChequeOcrResult ocr = null;
        in.secureedge.lending.platform.integration.api.FrmsPort.FrmsResult screening = null;
        CheckResult r = switch (type) {
            case PAN -> verifyEdge.verifyPan(person.pan(), person.name(), person.dob(), ref);
            case UPI_NAME -> verifyEdge.mobileToUpiName(person.mobile(), person.name(), ref);
            case PENNY_DROP -> {
                requireBank(bank);
                // task 38: a wrong IFSC is stopped here, before a paid provider call / a mandate or disbursal that bounces
                yield verifyEdge.verifyBankAccount(bank.accountNumber(), masters.requireValidIfsc(bank.ifsc()), person.name(), ref);
            }
            case CKYC -> {
                if (person.pan() == null || person.pan().isBlank()) {
                    throw new BusinessException(KycErrors.CKYC_NO_PAN, "The customer has no PAN: CKYC cannot be searched");
                }
                ckycHit = ckyc.search(person.pan(), person.dob(), person.name(), ref);
                yield ckycHit.toCheckResult();
            }
            case CHEQUE_OCR -> {
                if (cheque == null) {
                    throw new BusinessException(KycErrors.USE_CHEQUE_FLOW,
                            "Cheque OCR needs the cheque image: use /kyc/cheque-ocr");
                }
                ocr = verifyEdge.ocrCheque(cheque.content(), cheque.contentType(), person.name(), ref);
                yield ocr.toCheckResult();
            }
            case FRMS -> {
                screening = frms.screen(new in.secureedge.lending.platform.integration.api.FrmsPort.FrmsRequest(ref,
                        person.name(), person.pan(), person.dob(), person.mobile()));
                // the screening itself worked unless FRMS gave no answer; the decision is applied below
                yield new CheckResult(screening.decision() == in.secureedge.lending.platform.integration.api.FrmsPort
                        .Decision.ERROR ? VerificationStatus.ERROR : VerificationStatus.VERIFIED, null, screening.caseRef(),
                        screening.apiLogId(), screening.message());
            }
            case AADHAAR_OTP -> throw new BusinessException(KycErrors.USE_AADHAAR_FLOW,
                    "Aadhaar OTP is a two-step check: use /kyc/aadhaar-otp/request and /kyc/aadhaar-otp/verify");
            case IFSC -> {
                if (bank == null || bank.ifsc() == null || bank.ifsc().isBlank()) {
                    throw new BusinessException(KycErrors.BANK_DETAILS_REQUIRED, "IFSC is required");
                }
                yield verifyEdge.lookupIfsc(masters.requireValidIfsc(bank.ifsc()), ref);
            }
        };
        Integer score = type.isNameMatched() && r.status() == VerificationStatus.VERIFIED
                ? NameMatcher.score(person.name(), r.nameReturned()) : null;
        KycOutcome outcome = screening != null ? frmsOutcome(screening) : outcome(r.status(), score, type);
        // FRMS keeps its own decision as the provider status: a hard hit (BLOCK) is not "VERIFIED", so it cannot be overridden
        String providerStatus = screening != null ? screening.decision().name() : r.status().name();
        String message = screening != null ? frmsMessage(screening, outcome) : r.message();
        boolean chequeRead = ocr != null && ocr.readable() && r.status() == VerificationStatus.VERIFIED;
        String storedAccount = type == CheckType.PENNY_DROP ? bank.accountNumber() : chequeRead ? ocr.accountNumber() : null;
        String storedIfsc = chequeRead ? ocr.ifsc()
                : bank == null || bank.ifsc() == null ? null : bank.ifsc().toUpperCase();
        KycVerification v = verifications.save(new KycVerification(app.id(), applicant.applicantId(), type,
                providerStatus, outcome, score, r.nameReturned(), message, storedAccount, storedIfsc, r.vendorRef(),
                r.apiLogId(), userId));
        Map<String, Object> auditValue = new LinkedHashMap<>();
        auditValue.put("applicationId", app.id());
        auditValue.put("applicantId", applicant.applicantId());
        auditValue.put("checkType", type.name());
        auditValue.put("providerStatus", providerStatus);
        auditValue.put("outcome", outcome.name());
        auditValue.put("matchScore", score);
        auditValue.put("account", storedAccount == null ? null : Masking.last4(storedAccount));
        audit.record(AUDIT_ENTITY, v.getId(), "RUN_" + type.name(), null, auditValue);
        if (ckycHit != null) {
            recordCkycHit(app, applicant, v, ckycHit);
        }
        return v.getId();
    }

    /** Task 40: a new search replaces the applicant's earlier hits; a hit is kept so it can be downloaded. */
    private void recordCkycHit(ApplicationSummaryDto app, ApplicantRef applicant, KycVerification v,
            in.secureedge.lending.platform.integration.api.CkycPort.SearchResult hit) {
        ckycRecords.findByApplicantIdAndStatusIn(applicant.applicantId(), java.util.EnumSet.of(
                        in.secureedge.lending.los.kyc.model.CkycRecord.Status.FOUND,
                        in.secureedge.lending.los.kyc.model.CkycRecord.Status.OTP_SENT))
                .forEach(old -> old.mark(in.secureedge.lending.los.kyc.model.CkycRecord.Status.SUPERSEDED));
        if (hit.status() == VerificationStatus.VERIFIED) {
            ckycRecords.save(new in.secureedge.lending.los.kyc.model.CkycRecord(app.id(), applicant.applicantId(),
                    applicant.customerId(), v.getId(), hit.searchRef(), hit.maskedCkycNo(), hit.kycDate()));
        }
    }

    /**
     * Task 41: CLEAR passes, ALERT goes to an officer, a hard hit fails (not overridable). No answer from FRMS follows
     * {@code secureedge.kyc.frms.failure-mode}: closed = officer review, open = pass (and the message says it was not screened).
     */
    private KycOutcome frmsOutcome(in.secureedge.lending.platform.integration.api.FrmsPort.FrmsResult f) {
        return switch (f.decision()) {
            case CLEAR -> KycOutcome.PASSED;
            case ALERT -> KycOutcome.REVIEW;
            case BLOCK -> KycOutcome.FAILED;
            case ERROR -> frmsProps.failOpen() ? KycOutcome.PASSED : KycOutcome.REVIEW;
        };
    }

    private static String frmsMessage(in.secureedge.lending.platform.integration.api.FrmsPort.FrmsResult f, KycOutcome outcome) {
        String text = f.message();
        if (f.decision() == in.secureedge.lending.platform.integration.api.FrmsPort.Decision.ERROR
                && outcome == KycOutcome.PASSED) {
            text = "Not screened: " + (text == null ? "FRMS gave no answer" : text) + " (fail-open)";
        } else if (f.riskScore() != null && f.decision() != in.secureedge.lending.platform.integration.api.FrmsPort.Decision.CLEAR) {
            text = "Risk score " + f.riskScore() + (text == null ? "" : ": " + text);
        }
        return text;
    }

    /** Maps provider status + name score to PASSED / REVIEW / FAILED (bands in KycProperties). */
    KycOutcome outcome(VerificationStatus status, Integer score, CheckType type) {
        return switch (status) {
            case ERROR -> KycOutcome.REVIEW; // provider down -> manual verification by officer (Blueprint 11)
            case NOT_FOUND, INVALID -> KycOutcome.FAILED;
            case VERIFIED -> {
                if (!type.isNameMatched()) {
                    yield KycOutcome.PASSED;
                }
                if (score >= props.autoPass()) {
                    yield KycOutcome.PASSED;
                }
                yield score >= props.review() ? KycOutcome.REVIEW : KycOutcome.FAILED;
            }
        };
    }

    private KycViews.Summary summarize(ApplicationSummaryDto app, UserContext user) {
        List<ApplicantRef> applicants = applications.applicants(app.id());
        List<KycVerification> all = verifications.findByApplicationIdOrderByIdDesc(app.id());
        Map<String, Set<CheckType>> required = requiredByRole(app.productCode());
        Map<Long, String> deciders = users.displayNames(all.stream().map(KycVerification::getDecidedBy)
                .filter(Objects::nonNull).collect(Collectors.toSet()));

        boolean allPassed = true;
        List<ApplicantKyc> rows = new ArrayList<>();
        for (ApplicantRef a : applicants) {
            Set<CheckType> req = required.getOrDefault(a.role(), Set.of());
            List<CheckRow> checks = new ArrayList<>();
            for (CheckType t : CheckType.values()) {
                List<KycVerification> attempts = all.stream()
                        .filter(v -> v.getApplicantId().equals(a.applicantId()) && v.getCheckType() == t)
                        .sorted(Comparator.comparing(KycVerification::getId).reversed()).toList();
                KycVerification latest = attempts.isEmpty() ? null : attempts.get(0);
                String state = latest == null ? "NOT_RUN" : effectiveState(latest);
                boolean isReq = req.contains(t);
                if (isReq && !"PASSED".equals(state)) {
                    allPassed = false;
                }
                if (t == CheckType.FRMS && !isReq && !"PASSED".equals(state) && !"NOT_RUN".equals(state)) {
                    allPassed = false; // a fraud alert or hard hit holds KYC even when FRMS is not a required check
                }
                checks.add(new CheckRow(t.name(), isReq, state, latest == null ? null : attempt(latest, deciders),
                        attempts.size()));
            }
            rows.add(new ApplicantKyc(a.applicantId(), a.name(), a.role(), checks));
        }
        boolean stage = KYC_PENDING.equals(app.status());
        KycViews.Actions actions = new KycViews.Actions(
                stage && user.hasPermission(KycPermissions.RUN),
                stage && user.hasPermission(KycPermissions.DECIDE) && !Objects.equals(app.createdBy(), user.userId()),
                stage && allPassed && user.hasPermission(KycPermissions.COMPLETE),
                stage && user.hasPermission(KycPermissions.REJECT));
        return new KycViews.Summary(app.id(), app.status(), stage, rows, allPassed, actions);
    }

    private Map<String, Set<CheckType>> requiredByRole(String productCode) {
        List<KycRequirement> specific = requirements.findByProductCodeAndActiveTrue(productCode);
        List<KycRequirement> rules = specific.isEmpty() ? requirements.findByProductCodeIsNullAndActiveTrue() : specific;
        return rules.stream().collect(Collectors.groupingBy(KycRequirement::getApplicantRole,
                Collectors.mapping(KycRequirement::getCheckType, Collectors.toSet())));
    }

    private static String effectiveState(KycVerification v) {
        if (v.getDecision() == KycVerification.Decision.ACCEPTED) {
            return "PASSED";
        }
        if (v.getDecision() == KycVerification.Decision.REJECTED) {
            return "FAILED";
        }
        return v.getOutcome().name();
    }

    private static Attempt attempt(KycVerification v, Map<Long, String> deciders) {
        return new Attempt(v.getId(), v.getProviderStatus(), v.getOutcome().name(), v.getMatchScore(),
                v.getNameReturned(), v.getMessage(), Masking.last4(v.getAccountNumber()), v.getIfsc(), v.getVendorRef(),
                v.getRunBy(), v.getCreatedAt(), v.getDecision() == null ? null : v.getDecision().name(),
                v.getDecidedBy(), v.getDecidedBy() == null ? null : deciders.get(v.getDecidedBy()),
                v.getDecisionRemarks(), v.isOverridable());
    }

    private ApplicantRef applicant(Long applicationId, Long applicantId) {
        return applications.applicants(applicationId).stream()
                .filter(a -> a.applicantId().equals(applicantId)).findFirst()
                .orElseThrow(() -> new BusinessException(KycErrors.UNKNOWN_APPLICANT, "Applicant not on this application"));
    }

    private static void assertKycStage(ApplicationSummaryDto app) {
        if (!KYC_PENDING.equals(app.status())) {
            throw new BusinessException(KycErrors.WRONG_STAGE,
                    "KYC actions are allowed only while the application is KYC pending (current: " + app.status() + ")");
        }
    }

    private static void requireBank(BankDetails bank) {
        if (bank == null || bank.accountNumber() == null || bank.accountNumber().isBlank()
                || bank.ifsc() == null || bank.ifsc().isBlank()) {
            throw new BusinessException(KycErrors.BANK_DETAILS_REQUIRED,
                    "Account number and IFSC are required for penny drop");
        }
    }
}
