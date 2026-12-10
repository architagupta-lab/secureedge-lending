package in.secureedge.lending.los.documentation.service;

import in.secureedge.lending.los.documentation.model.LanguagePreference;
import in.secureedge.lending.los.documentation.model.LegalClause;
import in.secureedge.lending.los.documentation.config.BankProperties;
import in.secureedge.lending.los.documentation.dto.DocumentationViews;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import in.secureedge.lending.los.application.api.ApplicationApi;
import in.secureedge.lending.los.application.api.ApplicationSummaryDto;
import in.secureedge.lending.los.documentation.api.DocumentationApi;
import in.secureedge.lending.los.documentation.model.EsignRequest;
import in.secureedge.lending.los.documentation.repository.EsignRequestRepository;
import in.secureedge.lending.los.documentation.model.Kfs;
import in.secureedge.lending.los.documentation.repository.KfsRepository;
import in.secureedge.lending.los.documentation.model.Mandate;
import in.secureedge.lending.los.documentation.repository.MandateRepository;
import in.secureedge.lending.los.kyc.api.KycApi;
import in.secureedge.lending.los.kyc.api.VerifiedBankAccount;
import in.secureedge.lending.los.sanction.api.SanctionApi;
import in.secureedge.lending.los.sanction.api.SanctionApi.SanctionTerms;
import in.secureedge.lending.platform.audit.api.AuditApi;
import in.secureedge.lending.platform.batch.api.BusinessDateService;
import in.secureedge.lending.platform.common.security.CurrentUser;
import in.secureedge.lending.platform.common.security.UserContext;
import in.secureedge.lending.platform.common.util.Masking;
import in.secureedge.lending.platform.common.util.PiiCrypto;
import in.secureedge.lending.platform.common.exception.BusinessException;
import in.secureedge.lending.platform.common.exception.NotFoundException;
import in.secureedge.lending.platform.common.finance.AprCalculator;
import in.secureedge.lending.platform.common.finance.ScheduleCalculator;
import in.secureedge.lending.platform.common.money.Money;
import in.secureedge.lending.platform.common.money.Rate;
import in.secureedge.lending.platform.customer.api.CustomerApi;
import in.secureedge.lending.platform.customer.api.CustomerVerificationData;
import in.secureedge.lending.platform.document.api.DocumentApi;
import in.secureedge.lending.platform.document.api.DocumentDto;
import in.secureedge.lending.platform.integration.api.EsignPort;
import in.secureedge.lending.platform.integration.api.MandatePort;
import in.secureedge.lending.platform.masters.api.MastersApi;
import in.secureedge.lending.platform.notification.api.NotificationApi;
import in.secureedge.lending.platform.product.api.ProductApi;
import in.secureedge.lending.platform.product.api.ProductDto;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Stage 7 use-cases: generate documents, KFS acceptance, eSign, mandate. */
@Service
@RequiredArgsConstructor
@EnableConfigurationProperties(BankProperties.class)
public class DocumentationService implements DocumentationApi {

    static final String OWNER = "LOS_APPLICATION";
    private static final String AUDIT = "LOS_DOCUMENTATION";
    private static final Set<String> DOC_TYPES = Set.of("SANCTION_LETTER", "KFS", "KFS_LOCAL", "LOAN_AGREEMENT", "DP_NOTE",
            "SCHEDULE_OF_CHARGES", "ESIGN_PACK", "SIGNED_AGREEMENT", "REJECTION_LETTER");

    private final ApplicationApi applications;
    private final SanctionApi sanctions;
    private final KycApi kyc;
    private final CustomerApi customers;
    private final ProductApi products;
    private final MastersApi masters;
    private final DocumentApi documents;
    private final NotificationApi notifications;
    private final EsignPort esign;
    private final MandatePort mandates;
    private final BusinessDateService businessDate;
    private final AuditApi audit;
    private final PiiCrypto crypto;
    private final KfsRepository kfsRepo;
    private final EsignRequestRepository esignRepo;
    private final MandateRepository mandateRepo;
    private final in.secureedge.lending.los.documentation.repository.LanguagePreferenceRepository languages;
    private final in.secureedge.lending.los.documentation.repository.LegalClauseRepository legalClauses;
    private final BankProperties bank;
    private final ObjectMapper json;
    private final in.secureedge.lending.platform.ai.api.AiGateway ai;
    private final SecureRandom random = new SecureRandom();

    // ------------------------------------------------------------------ generation

    /** Generates sanction letter, KFS and agreement for the current sanction; supersedes older KFS. */
    @Transactional
    public Long generate(Long appId) {
        ApplicationSummaryDto app = applications.findSummary(appId).orElseThrow();
        SanctionTerms t = sanctions.currentSanction(appId)
                .orElseThrow(() -> new BusinessException("DOCN-100", "No current sanction"));
        kfsRepo.findByApplicationId(appId).forEach(Kfs::supersede);
        ProductDto p = products.findById(app.productId()).orElseThrow();
        var customer = customers.findById(app.primaryCustomerId()).orElseThrow();
        var branch = masters.findBranch(app.branchId()).orElseThrow();

        var schedule = ScheduleCalculator.build(Money.of(t.amount()), new Rate(t.roi()), t.tenureMonths(), Money.of(t.emi()));
        BigDecimal upfront = t.processingFee().add(t.feeGst());
        BigDecimal net = t.amount().subtract(upfront);
        BigDecimal apr = AprCalculator.apr(net, schedule);
        BigDecimal totalPayable = schedule.totalPayable().amount().add(upfront);

        Map<String, Object> m = new LinkedHashMap<>();
        m.put("bank", bank);
        m.put("app", app);
        m.put("product", p);
        m.put("branch", branch);
        m.put("customer", customer);
        // task 38: the borrower's communication address on the letter, KFS, agreement and DP note
        m.put("address", customers.communicationAddress(app.primaryCustomerId()).map(a -> a.singleLine()).orElse(null));
        m.put("terms", t);
        m.put("upfront", upfront);
        m.put("net", net);
        m.put("apr", apr);
        m.put("totalInterest", schedule.totalInterest().amount());
        m.put("totalPayable", totalPayable);
        m.put("schedule", schedule.instalments());
        m.put("lastInstalment", schedule.last());
        m.put("date", businessDate.today());
        m.put("fmt", new Fmt());
        // task 36: schedule of charges + the bank's legal clauses (agreement, DP note)
        m.put("charges", products.scheduleOfCharges(p.code()));
        var agreementClauses = legalClauses.findByDocumentTypeAndLanguageAndActiveTrueOrderByClauseNo("LOAN_AGREEMENT", "en");
        var dpClauses = legalClauses.findByDocumentTypeAndLanguageAndActiveTrueOrderByClauseNo("DP_NOTE", "en");
        m.put("agreementClauses", agreementClauses);
        m.put("dpClauses", dpClauses);
        m.put("agreementDraft", agreementClauses.stream().anyMatch(LegalClause::placeholder));
        m.put("dpDraft", dpClauses.isEmpty() || dpClauses.stream().anyMatch(LegalClause::placeholder));
        String language = languageOf(appId);

        String base = app.applicationNo().replace('/', '-');
        DocumentDto letter = documents.generatePdf(OWNER, appId, null, "SANCTION_LETTER", "sanction_letter", m,
                "Sanction-Letter-" + t.sanctionNo().replace('/', '-') + ".pdf");
        DocumentDto kfsDoc = documents.generatePdf(OWNER, appId, null, "KFS", "kfs", m, "KFS-" + base + ".pdf");
        DocumentDto agreement = documents.generatePdf(OWNER, appId, null, "LOAN_AGREEMENT", "loan_agreement", m,
                "Loan-Agreement-" + base + ".pdf");
        DocumentDto dpNote = documents.generatePdf(OWNER, appId, null, "DP_NOTE", "dp_note", m, "DP-Note-" + base + ".pdf");
        DocumentDto chargesDoc = documents.generatePdf(OWNER, appId, null, "SCHEDULE_OF_CHARGES", "schedule_of_charges", m,
                "Schedule-of-Charges-" + base + ".pdf");
        // Hindi copy for the customer; the English KFS stays the master (consistency check, legal record)
        DocumentDto kfsLocal = LanguagePreference.HINDI.equals(language)
                ? documents.generatePdf(OWNER, appId, null, "KFS_LOCAL", "kfs_hi", m, "KFS-Hindi-" + base + ".pdf",
                        LanguagePreference.HINDI)
                : null;
        Kfs kfs = kfsRepo.save(Kfs.builder().applicationId(appId).sanctionId(t.sanctionId()).kfsDocId(kfsDoc.id())
                .sanctionLetterDocId(letter.id()).agreementDocId(agreement.id()).apr(apr).netDisbursed(net)
                .totalInterest(schedule.totalInterest().amount()).totalPayable(totalPayable).language(language)
                .dpNoteDocId(dpNote.id()).chargesDocId(chargesDoc.id()).kfsLocalDocId(kfsLocal == null ? null : kfsLocal.id())
                .build());
        audit.record(AUDIT, kfs.getId(), "GENERATED", null, Map.of("sanctionNo", t.sanctionNo(), "apr", apr,
                "netDisbursed", net, "totalPayable", totalPayable, "language", language));
        return kfs.getId();
    }

    /** The customer's language for this application (task 36): {@code en} unless set to {@code hi}. */
    String languageOf(Long appId) {
        return languages.findByApplicationId(appId).map(LanguagePreference::getLanguage).orElse(LanguagePreference.ENGLISH);
    }

    // ------------------------------------------------------------------ KFS acceptance

    /** Opening the KFS records when it was first shown (must precede acceptance - Blueprint 4.4). */
    @Transactional
    public void markShown(Long appId, UserContext user) {
        applications.getVisible(appId, user);
        currentKfs(appId).markShown(Instant.now());
    }

    @Transactional
    public void sendOtp(Long appId, UserContext user) {
        ApplicationSummaryDto app = stage(appId, user, "SANCTIONED");
        Kfs kfs = currentKfs(appId);
        SanctionTerms t = sanctions.currentSanction(appId).orElseThrow();
        if (t.validTill().isBefore(businessDate.today())) {
            throw new BusinessException("DOCN-105", "Sanction validity has lapsed");
        }
        String otp = String.format("%06d", random.nextInt(1_000_000));
        kfs.issueOtp(crypto.hash(otp + ":" + kfs.getId()), Instant.now().plus(Duration.ofMinutes(bank.otpValidityMinutes())));
        CustomerVerificationData c = customers.findForVerification(app.primaryCustomerId()).orElseThrow();
        notifications.sendSms(c.mobile(), "KFS_ACCEPT_OTP", Map.of("appNo", app.applicationNo(), "amount",
                t.amount().setScale(0, RoundingMode.HALF_UP).toPlainString(), "otp", otp), Set.of("otp"),
                app.applicationNo() + "/KFS", kfs.getLanguage());
        audit.record(AUDIT, kfs.getId(), "OTP_SENT", null, Map.of("to", Masking.last4(c.mobile())));
    }

    /** OTP-verified acceptance: SANCTIONED -> CUSTOMER_ACCEPTED -> DOCUMENTATION. */
    @Transactional(noRollbackFor = BusinessException.class)
    public void accept(Long appId, String otp, UserContext user) {
        stage(appId, user, "SANCTIONED");
        Kfs kfs = currentKfs(appId);
        boolean ok = kfs.accept(crypto.hash(otp + ":" + kfs.getId()), Instant.now(),
                CurrentUser.clientIp().orElse(null), truncate(CurrentUser.userAgent().orElse(null)));
        if (!ok) {
            audit.record(AUDIT, kfs.getId(), "OTP_WRONG", null, Map.of("attempts", kfs.getOtpAttempts()));
            throw new BusinessException("DOCN-106", "Incorrect OTP (" + kfs.getOtpAttempts() + " of 5 attempts used)");
        }
        sanctions.markAccepted(appId);
        audit.record(AUDIT, kfs.getId(), "KFS_ACCEPTED", null, Map.of("ip", String.valueOf(kfs.getAcceptIp()),
                "device", String.valueOf(kfs.getAcceptDevice()), "apr", kfs.getApr()));
        applications.moveStage(appId, "SANCTIONED", "CUSTOMER_ACCEPTED", "KFS_ACCEPTED", null, user);
        applications.moveStage(appId, "CUSTOMER_ACCEPTED", "DOCUMENTATION", "AUTO_DOCUMENTATION", null, UserContext.system());
    }

    // ------------------------------------------------------------------ eSign

    @Transactional
    public EsignPort.Initiation initiateEsign(Long appId, UserContext user) {
        stage(appId, user, "DOCUMENTATION");
        Kfs kfs = currentKfs(appId);
        if (kfs.getStatus() != Kfs.Status.ACCEPTED) {
            throw new BusinessException("DOCN-107", "The customer must accept the KFS before signing the agreement");
        }
        var agreement = documents.open(kfs.getAgreementDocId());
        checkConsistency(appId, kfs, agreement.content());
        CustomerVerificationData c = customers.findForVerification(
                applications.findSummary(appId).orElseThrow().primaryCustomerId()).orElseThrow();
        // task 36: one signature covers agreement + DP note + schedule of charges (older sets: agreement only)
        Long signDocId = kfs.getAgreementDocId();
        byte[] toSign = agreement.content();
        if (kfs.getDpNoteDocId() != null) {
            toSign = EsignPack.merge(List.of(agreement.content(), documents.open(kfs.getDpNoteDocId()).content(),
                    documents.open(kfs.getChargesDocId()).content()));
            signDocId = documents.storeGeneratedFile(OWNER, appId, "ESIGN_PACK", "eSign-Pack-" + appId + ".pdf",
                    "application/pdf", toSign).id();
        }
        EsignPort.Initiation init = esign.initiate(toSign, c.name(), "APP-" + appId);
        esignRepo.findFirstByApplicationIdOrderByIdDesc(appId).filter(e -> "INITIATED".equals(e.getStatus()))
                .ifPresent(e -> e.ended("EXPIRED", Instant.now()));
        esignRepo.save(new EsignRequest(appId, kfs.getId(), signDocId, init.transactionId(), init.expiresAt()));
        audit.record(AUDIT, appId, "ESIGN_INITIATED", null, Map.of("txn", init.transactionId()));
        return init;
    }

    /**
     * Blueprint 16.2 #15 sanction consistency check before eSign: sanctioned terms vs KFS record vs the numbers printed
     * in the sanction letter, KFS and agreement. AUTO blocks on a mismatch; ASSIST / SHADOW only record the result
     * (visible in the AI panel); OFF = the manual documentation checklist (no change to the flow).
     */
    private void checkConsistency(Long appId, Kfs kfs, byte[] agreementPdf) {
        var app = applications.findSummary(appId).orElseThrow();
        var ctx = in.secureedge.lending.platform.ai.api.AiContext.of("LOS_APPLICATION", appId, app.productCode(), app.branchId());
        if (ai.modeFor(in.secureedge.lending.platform.ai.api.AiFeature.SANCTION_CONSISTENCY, ctx)
                == in.secureedge.lending.platform.ai.api.AiMode.OFF) {
            return; // fallback: manual checklist; documents are not even opened
        }
        SanctionTerms t = sanctions.currentSanction(appId).orElseThrow();
        List<String> money = List.of("amount", "roi", "tenureMonths", "emi", "processingFee", "feeGst", "apr");
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("terms", Map.of("sanctionId", t.sanctionId(), "amount", t.amount(), "roi", t.roi(), "tenureMonths",
                t.tenureMonths(), "emi", t.emi(), "processingFee", t.processingFee(), "feeGst", t.feeGst()));
        input.put("kfs", Map.of("sanctionId", kfs.getSanctionId(), "apr", kfs.getApr(), "netDisbursed", kfs.getNetDisbursed(),
                "totalInterest", kfs.getTotalInterest(), "totalPayable", kfs.getTotalPayable()));
        input.put("documents", List.of(
                Map.of("name", "Sanction letter", "text", pdfText(documents.open(kfs.getSanctionLetterDocId()).content()), "mustShow", money),
                Map.of("name", "Key Fact Statement", "text", pdfText(documents.open(kfs.getKfsDocId()).content()), "mustShow",
                        List.of("amount", "roi", "tenureMonths", "emi", "processingFee", "feeGst", "apr", "netDisbursed", "totalPayable")),
                Map.of("name", "Loan agreement", "text", pdfText(agreementPdf), "mustShow", money)));
        var r = ai.run(in.secureedge.lending.platform.ai.api.AiFeature.SANCTION_CONSISTENCY, ctx, input, JsonNode.class);
        if (r.isAuto() && !r.value().path("consistent").asBoolean()) {
            // survives the rollback of this request (the block itself is the control that must be auditable)
            audit.recordSecurityEvent(AUDIT, appId, "ESIGN_BLOCKED_INCONSISTENT", Map.of("inference", r.inferenceId(),
                    "reasons", r.reasons()));
            throw new BusinessException("DOCN-113", "Documents do not match the sanction - regenerate before eSign: "
                    + String.join("; ", r.reasons()));
        }
    }

    private static String pdfText(byte[] pdf) {
        try (var d = org.apache.pdfbox.Loader.loadPDF(pdf)) {
            var stripper = new org.apache.pdfbox.text.PDFTextStripper();
            stripper.setSortByPosition(true);
            return stripper.getText(d);
        } catch (java.io.IOException e) {
            throw new IllegalStateException("Cannot read generated document", e);
        }
    }

    /**
     * ASP callback (public endpoint, HMAC-verified, idempotent - Blueprint 11.1 webhooks).
     * Body: {"transactionId":"...","status":"SUCCESS|FAILED","signedPdfBase64":"..."}.
     */
    @Transactional
    public String esignCallback(String rawBody, String signature) {
        if (!esign.verifyCallback(rawBody, signature)) {
            throw new BusinessException("DOCN-108", "Invalid callback signature", HttpStatus.UNAUTHORIZED);
        }
        JsonNode body = read(rawBody);
        EsignRequest req = esignRepo.findByTxnId(body.path("transactionId").asText())
                .orElseThrow(() -> new NotFoundException("DOCN-404", "Unknown eSign transaction"));
        if (!"INITIATED".equals(req.getStatus())) {
            return req.getStatus(); // duplicate delivery: already processed
        }
        Instant now = Instant.now();
        if (req.getExpiresAt().isBefore(now)) {
            req.ended("EXPIRED", now);
            return "EXPIRED";
        }
        if (!"SUCCESS".equals(body.path("status").asText())) {
            req.ended("FAILED", now);
            audit.record(AUDIT, req.getApplicationId(), "ESIGN_FAILED", null, Map.of("txn", req.getTxnId()));
            return "FAILED";
        }
        byte[] signed = Base64.getDecoder().decode(body.path("signedPdfBase64").asText());
        DocumentDto doc = documents.storeTrusted(OWNER, req.getApplicationId(), null, "SIGNED_AGREEMENT",
                "Signed-Loan-Agreement-" + req.getApplicationId() + ".pdf", signed);
        req.signed(doc.id(), now);
        audit.record(AUDIT, req.getApplicationId(), "ESIGN_COMPLETED", null, Map.of("txn", req.getTxnId(),
                "sha256", doc.sha256()));
        applications.moveStage(req.getApplicationId(), "DOCUMENTATION", "PRE_DISBURSAL_CHECK", "ESIGN_COMPLETED",
                null, UserContext.system());
        return "SIGNED";
    }

    // ------------------------------------------------------------------ mandate

    @Transactional
    public void registerMandate(Long appId, String type, BigDecimal maxAmount, UserContext user) {
        ApplicationSummaryDto app = applications.getVisible(appId, user);
        if (!Set.of("DOCUMENTATION", "PRE_DISBURSAL_CHECK").contains(app.status())) {
            throw new BusinessException("DOCN-109", "Mandates are registered in documentation / pre-disbursal");
        }
        if (mandateRepo.findFirstByApplicationIdOrderByIdDesc(appId).filter(x -> "ACTIVE".equals(x.getStatus())).isPresent()) {
            throw new BusinessException("DOCN-110", "An active mandate already exists");
        }
        VerifiedBankAccount acc = kyc.verifiedBankAccount(appId).orElseThrow(() -> new BusinessException("DOCN-111",
                "No penny-drop-verified bank account for the borrower"));
        SanctionTerms t = sanctions.currentSanction(appId).orElseThrow();
        BigDecimal max = maxAmount != null ? maxAmount : t.emi().multiply(BigDecimal.valueOf(2));
        if (max.compareTo(t.emi()) < 0) {
            throw new BusinessException("DOCN-112", "Mandate limit must be at least the EMI");
        }
        var r = mandates.register(type, acc.accountNumber(), acc.ifsc(), acc.accountHolderName(), max, app.applicationNo());
        Mandate saved = mandateRepo.save(new Mandate(appId, type, r.umrn(), acc.accountNumber(), acc.ifsc(), max, r.status(),
                r.message(), r.apiLogId()));
        audit.record(AUDIT, saved.getId(), "MANDATE_" + r.status(), null, Map.of("type", type, "umrn",
                String.valueOf(r.umrn()), "account", Masking.last4(acc.accountNumber()), "maxAmount", max));
    }

    // ------------------------------------------------------------------ queries

    @Override
    @Transactional(readOnly = true)
    public Status status(Long appId) {
        Optional<Kfs> kfs = kfsRepo.findFirstByApplicationIdOrderByIdDesc(appId);
        Optional<Mandate> mandate = mandateRepo.findFirstByApplicationIdOrderByIdDesc(appId);
        Optional<EsignRequest> signedReq = esignRepo.findFirstByApplicationIdOrderByIdDesc(appId)
                .filter(e -> "SIGNED".equals(e.getStatus()));
        boolean dpNoteSigned = signedReq.flatMap(e -> kfsRepo.findById(e.getKfsId()))
                .map(k -> k.getDpNoteDocId() != null).orElse(false);
        return new Status(kfs.map(k -> k.getStatus() == Kfs.Status.ACCEPTED).orElse(false),
                kfs.map(Kfs::getAcceptedAt).orElse(null), signedReq.isPresent(), dpNoteSigned,
                mandate.map(x -> "ACTIVE".equals(x.getStatus())).orElse(false), mandate.map(Mandate::getType).orElse(null),
                mandate.map(Mandate::getUmrn).orElse(null));
    }

    @Transactional(readOnly = true)
    public DocumentationViews.Summary summary(Long appId, UserContext user) {
        ApplicationSummaryDto app = applications.getVisible(appId, user);
        Optional<Kfs> kfs = kfsRepo.findFirstByApplicationIdOrderByIdDesc(appId);
        Optional<EsignRequest> es = esignRepo.findFirstByApplicationIdOrderByIdDesc(appId);
        Optional<Mandate> md = mandateRepo.findFirstByApplicationIdOrderByIdDesc(appId);
        List<DocumentDto> docs = documents.list(OWNER, appId).stream()
                .filter(d -> DOC_TYPES.contains(d.docType()))
                .toList();
        String s = app.status();
        boolean kfsGenerated = kfs.map(k -> k.getStatus() == Kfs.Status.GENERATED).orElse(false);
        var actions = new DocumentationViews.Actions(
                "SANCTIONED".equals(s) && kfsGenerated && user.hasPermission("LOS_KFS:ACCEPT"),
                "DOCUMENTATION".equals(s) && user.hasPermission("LOS_ESIGN:INITIATE")
                        && es.map(e -> !"SIGNED".equals(e.getStatus())).orElse(true),
                Set.of("DOCUMENTATION", "PRE_DISBURSAL_CHECK").contains(s) && user.hasPermission("LOS_MANDATE:REGISTER")
                        && md.map(x -> !"ACTIVE".equals(x.getStatus())).orElse(true),
                Set.of("SANCTIONED").contains(s) && kfs.isEmpty() && user.hasPermission("LOS_DOCS:GENERATE"));
        return new DocumentationViews.Summary(appId, s,
                kfs.map(k -> new DocumentationViews.KfsView(k.getId(), k.getStatus().name(), k.getApr(), k.getNetDisbursed(),
                        k.getTotalInterest(), k.getTotalPayable(), k.getShownAt(), k.getAcceptedAt(), k.getAcceptIp(),
                        k.getAcceptDevice(), k.getKfsDocId(), k.getSanctionLetterDocId(), k.getAgreementDocId(),
                        k.getLanguage(), k.getKfsLocalDocId(), k.getDpNoteDocId(), k.getChargesDocId())).orElse(null),
                es.map(e -> new DocumentationViews.EsignView(e.getTxnId(), e.getStatus(), e.getExpiresAt(),
                        e.getSignedDocumentId(), e.getCompletedAt())).orElse(null),
                md.map(x -> new DocumentationViews.MandateView(x.getType(), x.getUmrn(), Masking.last4(x.getBankAccount()),
                        x.getIfsc(), x.getMaxAmount(), x.getStatus(), x.getMessage())).orElse(null),
                docs.stream().map(d -> new DocumentationViews.Doc(d.id(), d.docType(), d.fileName(), d.sha256(),
                        d.uploadedAt())).toList(),
                bank.coolingOffDays(), actions);
    }

    // ------------------------------------------------------------------ internals

    private Kfs currentKfs(Long appId) {
        return kfsRepo.findFirstByApplicationIdOrderByIdDesc(appId)
                .orElseThrow(() -> new BusinessException("DOCN-100", "Documents not generated yet"));
    }

    private ApplicationSummaryDto stage(Long appId, UserContext user, String stage) {
        ApplicationSummaryDto app = applications.getVisible(appId, user);
        if (!stage.equals(app.status())) {
            throw new BusinessException("DOCN-109", "Allowed only in " + stage + " (current: " + app.status() + ")");
        }
        return app;
    }

    private JsonNode read(String raw) {
        try {
            return json.readTree(raw);
        } catch (Exception e) {
            throw new BusinessException("DOCN-108", "Malformed callback", HttpStatus.BAD_REQUEST);
        }
    }

    private static String truncate(String s) {
        return s == null || s.length() <= 250 ? s : s.substring(0, 250);
    }

    /** Formatting helpers for templates (Indian grouping, 2 decimals). */
    public static final class Fmt {
        private final in.secureedge.lending.platform.common.finance.IndianFormat shared =
                new in.secureedge.lending.platform.common.finance.IndianFormat();

        public String inr(BigDecimal v) {
            return shared.inr(v);
        }

        public String money(Money m) {
            return inr(m.amount());
        }
    }
}
