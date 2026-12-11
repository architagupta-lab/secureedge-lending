package in.secureedge.lending.platform.privacy.service;

import in.secureedge.lending.platform.audit.api.AuditApi;
import in.secureedge.lending.platform.common.exception.BusinessException;
import in.secureedge.lending.platform.common.exception.NotFoundException;
import in.secureedge.lending.platform.common.security.UserContext;
import in.secureedge.lending.platform.customer.api.CustomerApi;
import in.secureedge.lending.platform.customer.api.CustomerSummaryDto;
import in.secureedge.lending.platform.document.api.DocumentApi;
import in.secureedge.lending.platform.document.api.DocumentDto;
import in.secureedge.lending.platform.notification.api.NotificationApi;
import in.secureedge.lending.platform.privacy.api.ConsentChangedEvent;
import in.secureedge.lending.platform.privacy.api.PersonalDataContributor;
import in.secureedge.lending.platform.privacy.api.PersonalDataContributor.DataSection;
import in.secureedge.lending.platform.privacy.api.PrivacyApi;
import in.secureedge.lending.platform.privacy.repository.PrivacyJdbcRepository;
import in.secureedge.lending.platform.privacy.dto.PrivacyViews.Consent;
import in.secureedge.lending.platform.privacy.dto.PrivacyViews.Notice;
import in.secureedge.lending.platform.privacy.dto.PrivacyViews.NoticeAck;
import in.secureedge.lending.platform.privacy.dto.PrivacyViews.Purpose;
import in.secureedge.lending.platform.privacy.dto.PrivacyViews.Request;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * DPDP: privacy notice, consent register, data principal requests.
 *
 * <ul>
 *   <li>Notice: versioned per language; a new version is published by an admin. The customer's acknowledgement is recorded
 *       (mode, reference) and a consent captured in the register needs a notice acknowledged first.</li>
 *   <li>Consent: per purpose, never deleted; withdrawal closes the row (with a reason) and is as easy as giving it. A purpose
 *       needed to provide the loan (KYC) cannot be withdrawn - the customer asks for erasure after closure instead. Every
 *       change is published as {@link ConsentChangedEvent}; the bureau pull stops after BUREAU_PULL is withdrawn.</li>
 *   <li>Requests: access / correction / erasure / grievance / nomination with a due date ({@code request-due-days});
 *       an access request gets a data summary PDF built from every module's {@link PersonalDataContributor}; closing a
 *       request is maker-checker. Overdue requests raise a daily ops alert.</li>
 * </ul>
 */
@Service
public class PrivacyService implements PrivacyApi {

    private static final Logger log = LoggerFactory.getLogger(PrivacyService.class);
    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private static final String AUDIT = "PRIVACY";
    static final String OWNER = "PRIVACY_REQUEST";
    private static final Set<String> MODES = Set.of("OTP", "SIGNED_FORM", "DIGITAL");
    private static final Set<String> LANGUAGES = Set.of("en", "hi");
    private static final Set<String> TYPES = Set.of("ACCESS", "CORRECTION", "ERASURE", "GRIEVANCE", "NOMINATION");
    private static final Set<String> CHANNELS = Set.of("BRANCH", "EMAIL", "PHONE", "LETTER", "ONLINE");

    private final PrivacyJdbcRepository repo;
    private final CustomerApi customers;
    private final DocumentApi documents;
    private final NotificationApi notifications;
    private final AuditApi audit;
    private final ApplicationEventPublisher events;
    private final Clock clock;
    private final org.springframework.beans.factory.ObjectProvider<PersonalDataContributor> contributors;
    private final int dueDays;
    private final boolean requireNotice;
    private final RetentionService retention;

    PrivacyService(PrivacyJdbcRepository repo, CustomerApi customers, DocumentApi documents, NotificationApi notifications,
            AuditApi audit, ApplicationEventPublisher events, Clock clock,
            org.springframework.beans.factory.ObjectProvider<PersonalDataContributor> contributors,
            @Value("${secureedge.privacy.request-due-days:30}") int dueDays,
            @Value("${secureedge.privacy.require-notice-before-consent:true}") boolean requireNotice,
            RetentionService retention) {
        this.retention = retention;
        this.repo = repo;
        this.customers = customers;
        this.documents = documents;
        this.notifications = notifications;
        this.audit = audit;
        this.events = events;
        this.clock = clock;
        this.contributors = contributors;
        this.dueDays = dueDays;
        this.requireNotice = requireNotice;
    }

    // ------------------------------------------------------------------ views

    public record PurposeState(String purpose, String description, boolean withdrawable, String status, Long consentId,
            Instant since) {
    }

    public record CustomerPrivacy(Long customerId, int currentNoticeVersion, Integer acknowledgedNoticeVersion,
            boolean noticeDue, List<PurposeState> purposes, List<NoticeAck> acknowledgements, List<Consent> consents,
            List<Request> requests) {
    }

    @Transactional(readOnly = true)
    public Notice currentNotice(String language) {
        String lang = language == null || !LANGUAGES.contains(language) ? "en" : language;
        return repo.currentNotice(lang, today()).or(() -> repo.currentNotice("en", today()))
                .orElseThrow(() -> new NotFoundException("PRV-404", "No privacy notice is in effect"));
    }

    @Transactional(readOnly = true)
    public CustomerPrivacy customer(Long customerId) {
        requireCustomer(customerId);
        int current = currentNotice("en").version();
        Integer acked = repo.latestAckedVersion(customerId).orElse(null);
        List<PurposeState> states = new ArrayList<>();
        for (Purpose p : repo.purposes()) {
            Optional<Consent> c = repo.latestConsent(customerId, p.code());
            states.add(new PurposeState(p.code(), p.description(), p.withdrawable(), c.map(Consent::status).orElse("NOT_GIVEN"),
                    c.map(Consent::id).orElse(null),
                    c.map(x -> "WITHDRAWN".equals(x.status()) ? x.withdrawnAt() : x.givenAt()).orElse(null)));
        }
        return new CustomerPrivacy(customerId, current, acked, acked == null || acked < current, states, repo.acks(customerId),
                repo.consents(customerId), repo.requests(customerId));
    }

    // ------------------------------------------------------------------ notice

    @Transactional
    public Notice publishNotice(String title, String body, String titleHi, String bodyHi, LocalDate effectiveFrom,
            UserContext user) {
        LocalDate from = effectiveFrom == null ? today() : effectiveFrom;
        require(!from.isBefore(today()), "PRV-101", "A new notice cannot take effect in the past");
        require(blank(titleHi) == blank(bodyHi), "PRV-101", "Give both the Hindi title and text, or neither");
        int version = repo.maxNoticeVersion() + 1;
        repo.insertNotice(version, "en", title.trim(), body.trim(), from, user.userId());
        if (!blank(titleHi)) {
            repo.insertNotice(version, "hi", titleHi.trim(), bodyHi.trim(), from, user.userId());
        }
        audit.record(AUDIT, (long) version, "NOTICE_PUBLISH", null,
                Map.of("version", version, "effectiveFrom", from.toString(), "hindi", !blank(titleHi)));
        return repo.notice(version, "en").orElseThrow();
    }

    @Transactional
    public Long acknowledgeNotice(Long customerId, Integer version, String language, String mode, String reference,
            Long applicationId, UserContext user) {
        requireCustomer(customerId);
        require(MODES.contains(mode), "PRV-103", "mode must be one of " + MODES);
        String lang = language == null || !LANGUAGES.contains(language) ? "en" : language;
        int v = version == null ? currentNotice(lang).version() : version;
        Notice n = repo.notice(v, lang).or(() -> repo.notice(v, "en"))
                .orElseThrow(() -> new NotFoundException("PRV-404", "Privacy notice version " + v + " not found"));
        Long id = repo.insertAck(customerId, n.version(), n.language(), mode, trim(reference), applicationId, user.userId(), now());
        audit.record(AUDIT, customerId, "NOTICE_ACK", null, map("noticeVersion", n.version(), "language", n.language(),
                "mode", mode, "applicationId", applicationId));
        return id;
    }

    // ------------------------------------------------------------------ consents

    @Transactional
    public Long giveConsent(Long customerId, String purpose, String mode, String reference, Long applicationId,
            UserContext user) {
        requireCustomer(customerId);
        repo.purpose(purpose).orElseThrow(() -> new BusinessException("PRV-102", "Unknown consent purpose " + purpose));
        require(MODES.contains(mode), "PRV-103", "mode must be one of " + MODES);
        Integer notice = repo.latestAckedVersion(customerId).orElse(null);
        require(notice != null || !requireNotice, "PRV-105",
                "Give the customer the privacy notice first (record the acknowledgement), then take the consent");
        Long id = insert(customerId, purpose, mode, reference, notice, applicationId, "REGISTER", user.userId());
        return id;
    }

    @Override
    @Transactional
    public void recordConsent(Long customerId, String purpose, String mode, String reference, Long applicationId, String source,
            Long userId) {
        if (repo.purpose(purpose).isEmpty()) {
            log.warn("Consent purpose {} is not in prv_purpose: not recorded in the register", purpose);
            return;
        }
        insert(customerId, purpose, MODES.contains(mode) ? mode : "DIGITAL", reference,
                repo.latestAckedVersion(customerId).orElse(null), applicationId, source, userId);
    }

    private Long insert(Long customerId, String purpose, String mode, String reference, Integer notice, Long applicationId,
            String source, Long userId) {
        Instant at = now();
        Long id = repo.insertConsent(customerId, purpose, mode, trim(reference), notice, applicationId, source, userId, at);
        audit.record(AUDIT, id, "CONSENT_GIVEN", null, map("customerId", customerId, "purpose", purpose, "mode", mode,
                "noticeVersion", notice, "applicationId", applicationId, "source", source));
        events.publishEvent(new ConsentChangedEvent(customerId, purpose, true, at));
        return id;
    }

    @Transactional
    public void withdrawConsent(Long customerId, Long consentId, String reason, UserContext user) {
        Consent c = repo.consent(consentId).filter(x -> x.customerId().equals(customerId))
                .orElseThrow(() -> new NotFoundException("PRV-404", "Consent not found"));
        require("GIVEN".equals(c.status()), "PRV-104", "This consent is already withdrawn");
        Purpose p = repo.purpose(c.purpose()).orElseThrow();
        require(p.withdrawable(), "PRV-104", "Consent for " + p.code() + " is needed to provide the loan and cannot be withdrawn"
                + " while it runs; the customer can ask for erasure (a data request) once the loan is closed");
        if (reason == null || reason.trim().length() < 5) {
            throw new BusinessException("PRV-104", "Give the reason the customer stated (min 5 characters)");
        }
        Instant at = now();
        repo.withdraw(consentId, user.userId(), reason.trim(), at);
        audit.record(AUDIT, consentId, "CONSENT_WITHDRAWN", Map.of("status", "GIVEN"),
                map("status", "WITHDRAWN", "purpose", c.purpose(), "customerId", customerId, "reason", reason.trim()));
        events.publishEvent(new ConsentChangedEvent(customerId, c.purpose(), false, at));
    }

    @Override
    @Transactional(readOnly = true)
    public boolean isWithdrawn(Long customerId, String purpose) {
        return repo.latestConsent(customerId, purpose).map(c -> "WITHDRAWN".equals(c.status())).orElse(false);
    }

    // ------------------------------------------------------------------ data principal requests

    @Transactional
    public Request logRequest(Long customerId, String type, String channel, String details, UserContext user) {
        requireCustomer(customerId);
        require(TYPES.contains(type), "PRV-106", "type must be one of " + TYPES);
        require(CHANNELS.contains(channel), "PRV-106", "channel must be one of " + CHANNELS);
        Instant at = now();
        String no = repo.nextRequestNo(at.atZone(IST).getYear());
        Long id = repo.insertRequest(no, customerId, type, channel, details.trim(), at, at.plus(Duration.ofDays(dueDays)),
                user.userId());
        Request r = repo.request(id).orElseThrow();
        audit.record(AUDIT, id, "REQUEST_LOGGED", null, map("requestNo", no, "customerId", customerId, "type", type,
                "channel", channel, "dueAt", r.dueAt().toString()));
        return r;
    }

    @Transactional(readOnly = true)
    public Request request(Long id) {
        return repo.request(id).orElseThrow(() -> new NotFoundException("PRV-404", "Request not found"));
    }

    @Transactional(readOnly = true)
    public List<Request> openRequests(boolean overdueOnly) {
        return repo.openRequests(overdueOnly, now());
    }

    /** Access request: the customer's data summary as a PDF (every module's part), stored on the request. */
    @Transactional
    public DocumentDto dataSummary(Long requestId, UserContext user) {
        Request r = request(requestId);
        require("OPEN".equals(r.status()), "PRV-107", "The request is already closed");
        require("ACCESS".equals(r.type()), "PRV-107", "A data summary is prepared for an ACCESS request");
        CustomerSummaryDto c = customers.findById(r.customerId()).orElseThrow();
        List<DataSection> sections = new ArrayList<>();
        sections.add(new DataSection("Personal details", List.of("Item", "Value"), List.of(
                List.of("Customer ID (CIF)", s(c.cifNo())), List.of("Name", s(c.name())),
                List.of("Date of birth", c.dob() == null ? "-" : c.dob().toString()), List.of("PAN", s(c.panMasked())),
                List.of("Mobile", s(c.mobileMasked())), List.of("E-mail", s(c.emailMasked())),
                List.of("Address", customers.communicationAddress(c.id()).map(a -> a.singleLine()).orElse("-"))), List.of()));
        for (PersonalDataContributor contributor : contributors.orderedStream().toList()) {
            try {
                sections.addAll(contributor.describe(r.customerId()));
            } catch (RuntimeException e) {
                log.error("Data summary part from {} failed", contributor.getClass().getSimpleName(), e);
                throw new BusinessException("PRV-108", "Part of the data summary could not be prepared; try again");
            }
        }
        sections.add(consentSection(r.customerId()));
        List<String> sharedWith = sections.stream().flatMap(x -> x.sharedWith().stream()).distinct().toList();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("request", r);
        m.put("customer", c);
        m.put("sections", sections);
        m.put("sharedWith", sharedWith);
        m.put("generatedOn", today());
        DocumentDto doc = documents.generatePdf(OWNER, requestId, null, "DATA_SUMMARY", "privacy_data_summary", m,
                "Data-Summary-" + r.requestNo().replace('/', '-') + ".pdf");
        repo.setSummary(requestId, doc.id());
        audit.record(AUDIT, requestId, "DATA_SUMMARY", null, map("documentId", doc.id(), "sections", sections.size()));
        return doc;
    }

    @Transactional(readOnly = true)
    public DocumentApi.DocumentContent summaryContent(Long requestId) {
        Request r = request(requestId);
        require(r.summaryDocId() != null, "PRV-107", "No data summary has been prepared for this request");
        return documents.open(r.summaryDocId());
    }

    @Transactional
    public Request decide(Long requestId, String decision, String resolution, UserContext user) {
        Request r = request(requestId);
        require("OPEN".equals(r.status()), "PRV-107", "The request is already closed");
        require(Set.of("COMPLETED", "REJECTED").contains(decision), "PRV-106", "decision must be COMPLETED or REJECTED");
        require(!Objects.equals(r.createdBy(), user.userId()), "PRV-109",
                "The officer who logged the request cannot close it (maker-checker)");
        require(!"COMPLETED".equals(decision) || !"ACCESS".equals(r.type()) || r.summaryDocId() != null, "PRV-107",
                "Prepare the data summary before completing an access request");
        if (resolution == null || resolution.trim().length() < 10) {
            throw new BusinessException("PRV-106",
                    "Write what was done or why it was refused (min 10 characters) - it is the reply to the customer");
        }
        if ("ERASURE".equals(r.type()) && "COMPLETED".equals(decision)) {
            if (!user.hasPermission("PRIVACY:ERASE")) {
                throw new in.secureedge.lending.platform.common.exception.AccessDeniedBusinessException("PRV-111",
                        "Completing an erasure request needs the PRIVACY:ERASE permission");
            }
            retention.eraseForRequest(r.customerId(), requestId, user.userId());
        }
        repo.decide(requestId, decision, resolution.trim(), user.userId(), now());
        audit.record(AUDIT, requestId, "REQUEST_" + decision, Map.of("status", "OPEN"),
                map("status", decision, "resolution", resolution.trim(), "overdue", now().isAfter(r.dueAt())));
        return request(requestId);
    }

    @Scheduled(cron = "${secureedge.privacy.overdue-cron:0 30 9 * * *}", zone = "Asia/Kolkata")
    void overdueAlert() {
        try {
            List<Request> overdue = repo.openRequests(true, now());
            if (!overdue.isEmpty()) {
                notifications.alertOps("Data requests overdue", overdue.size() + " data principal request(s) are past their due "
                        + "date, oldest " + overdue.get(0).requestNo() + " (due " + overdue.get(0).dueAt() + ").");
            }
        } catch (RuntimeException e) {
            log.error("Privacy overdue check failed", e);
        }
    }

    // ------------------------------------------------------------------ helpers

    private DataSection consentSection(Long customerId) {
        List<List<String>> rows = new ArrayList<>();
        for (Consent c : repo.consents(customerId)) {
            rows.add(List.of(c.purpose(), c.status(), c.givenAt().atZone(IST).toLocalDate().toString(),
                    c.withdrawnAt() == null ? "-" : c.withdrawnAt().atZone(IST).toLocalDate().toString()));
        }
        return new DataSection("Consents", List.of("Purpose", "Status", "Given on", "Withdrawn on"), rows, List.of());
    }

    private void requireCustomer(Long customerId) {
        customers.findById(customerId).orElseThrow(() -> new NotFoundException("CUS-404", "Customer not found"));
    }

    private Instant now() {
        return clock.instant();
    }

    private LocalDate today() {
        return clock.instant().atZone(IST).toLocalDate();
    }

    private static void require(boolean ok, String code, String message) {
        if (!ok) {
            throw new BusinessException(code, message);
        }
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    private static String trim(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static String s(String v) {
        return v == null || v.isBlank() ? "-" : v;
    }

    /** Map that allows null values (audit payloads). */
    private static Map<String, Object> map(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put((String) kv[i], kv[i + 1]);
        }
        return m;
    }
}
