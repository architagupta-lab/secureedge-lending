package in.secureedge.lending.platform.privacy.service;

import in.secureedge.lending.platform.audit.api.AuditApi;
import in.secureedge.lending.platform.common.exception.AccessDeniedBusinessException;
import in.secureedge.lending.platform.common.exception.BusinessException;
import in.secureedge.lending.platform.common.exception.NotFoundException;
import in.secureedge.lending.platform.common.security.UserContext;
import in.secureedge.lending.platform.common.util.Masking;
import in.secureedge.lending.platform.customer.api.CustomerApi;
import in.secureedge.lending.platform.customer.api.CustomerContact;
import in.secureedge.lending.platform.document.api.DocumentApi;
import in.secureedge.lending.platform.document.api.DocumentDto;
import in.secureedge.lending.platform.integration.api.EmailPort;
import in.secureedge.lending.platform.notification.api.NotificationApi;
import in.secureedge.lending.platform.privacy.dto.PrivacyViews.Breach;
import in.secureedge.lending.platform.privacy.repository.PrivacyOpsJdbcRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Personal data breach register (DPDP Act s.8(6), DPDP Rules: intimation to the Board without delay, a detailed report within
 * 72 hours of becoming aware, and notice to each affected customer without delay).
 *
 * <p>Recording a breach alerts ops at once with the report deadline. Affected customers are added and told by e-mail
 * (those without e-mail are counted for a branch letter / call). The Board intimation and the detailed report (PDF:
 * description, nature, extent, timing, location, likely impact, measures, contact) are recorded with their references. An
 * hourly check alerts ops about reports due within 24 hours or overdue. Closing is maker-checker.
 */
@Service
public class BreachService {

    private static final Logger log = LoggerFactory.getLogger(BreachService.class);
    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private static final String AUDIT = "PRIVACY_BREACH";
    static final String OWNER = "PRIVACY_BREACH";
    private static final Duration REPORT_WITHIN = Duration.ofHours(72);
    private static final Set<String> NATURES = Set.of("UNAUTHORISED_ACCESS", "DISCLOSURE", "LOSS", "ALTERATION", "DESTRUCTION",
            "UNAVAILABILITY", "OTHER");

    private final PrivacyOpsJdbcRepository repo;
    private final CustomerApi customers;
    private final DocumentApi documents;
    private final EmailPort email;
    private final NotificationApi notifications;
    private final AuditApi audit;
    private final Clock clock;

    BreachService(PrivacyOpsJdbcRepository repo, CustomerApi customers, DocumentApi documents, EmailPort email,
            NotificationApi notifications, AuditApi audit, Clock clock) {
        this.repo = repo;
        this.customers = customers;
        this.documents = documents;
        this.email = email;
        this.notifications = notifications;
        this.audit = audit;
        this.clock = clock;
    }

    public record NewBreach(String title, String description, String nature, String dataCategories, String location,
            Instant occurredFrom, Instant occurredTo, Instant discoveredAt, Integer estimatedAffected, String likelyImpact,
            String mitigation, String contactPerson) {
    }

    @Transactional
    public Breach record(NewBreach b, UserContext user) {
        if (!NATURES.contains(b.nature())) {
            throw new BusinessException("PRV-120", "nature must be one of " + NATURES);
        }
        Instant now = clock.instant();
        Instant discovered = b.discoveredAt() == null ? now : b.discoveredAt();
        if (discovered.isAfter(now)) {
            throw new BusinessException("PRV-120", "The breach cannot be discovered in the future");
        }
        Instant due = discovered.plus(REPORT_WITHIN);
        String no = repo.nextBreachNo(now.atZone(IST).getYear());
        Long id = repo.insertBreach(no, b.title().trim(), b.description().trim(), b.nature(), b.dataCategories().trim(),
                b.location(), b.occurredFrom(), b.occurredTo(), discovered, due, b.estimatedAffected(), b.likelyImpact(),
                b.mitigation(), b.contactPerson().trim(), user.userId());
        audit.record(AUDIT, id, "RECORDED", null, Map.of("breachNo", no, "nature", b.nature(), "reportDueAt", due.toString()));
        notifications.alertOps("Personal data breach " + no, b.title().trim() + ". Intimate the Data Protection Board without delay;"
                + " the detailed report is due by " + due.atZone(IST).toLocalDateTime() + " IST (72 hours from discovery).");
        return get(id);
    }

    @Transactional(readOnly = true)
    public Breach get(Long id) {
        return repo.breach(id).orElseThrow(() -> new NotFoundException("PRV-404", "Breach not found"));
    }

    @Transactional(readOnly = true)
    public List<Breach> list(boolean openOnly) {
        return repo.breaches(openOnly);
    }

    @Transactional
    public Breach update(Long id, String likelyImpact, String mitigation, Integer estimatedAffected, UserContext user) {
        Breach b = open(id);
        repo.update(id, likelyImpact, mitigation, estimatedAffected);
        audit.record(AUDIT, id, "UPDATED", null, map("likelyImpact", likelyImpact, "mitigation", mitigation,
                "estimatedAffected", estimatedAffected, "by", user.userId()));
        return get(b.id());
    }

    @Transactional
    public Breach addAffected(Long id, List<Long> customerIds, UserContext user) {
        open(id);
        int added = 0;
        for (Long c : customerIds) {
            if (customers.findById(c).isEmpty()) {
                throw new NotFoundException("CUS-404", "Customer " + c + " not found");
            }
            added += repo.addCustomer(id, c);
        }
        audit.record(AUDIT, id, "AFFECTED_ADDED", null, Map.of("added", added, "total", repo.countCustomers(id)));
        return get(id);
    }

    /** Tells every affected customer not yet told: e-mail where there is one; the rest are counted for a letter / call. */
    @Transactional
    public Breach notifyCustomers(Long id, UserContext user) {
        Breach b = open(id);
        int sent = 0;
        int toContact = 0;
        Instant now = clock.instant();
        for (Long c : repo.customersToNotify(id)) {
            Optional<CustomerContact> contact = customers.contactFor(c);
            String to = contact.map(CustomerContact::email).orElse(null);
            if (to == null || to.isBlank()) {
                toContact++;
                continue;
            }
            try {
                email.send(to, "Important: an incident involving your personal data", body(b, contact.get().name()),
                        b.breachNo() + "/" + c);
                repo.markNotified(id, c, "EMAIL", now);
                sent++;
            } catch (RuntimeException e) {
                toContact++;
                log.warn("Breach notice to {} failed: {}", Masking.email(to), e.getMessage());
            }
        }
        repo.recordNotice(id, sent, toContact, now);
        audit.record(AUDIT, id, "CUSTOMERS_NOTIFIED", null, Map.of("emailed", sent, "toContact", toContact, "by",
                String.valueOf(user.userId())));
        return get(id);
    }

    @Transactional
    public Breach intimateBoard(Long id, String reference, UserContext user) {
        Breach b = open(id);
        if (!"OPEN".equals(b.status())) {
            throw new BusinessException("PRV-121", "The Board has already been informed of this breach");
        }
        repo.intimate(id, reference.trim(), clock.instant());
        audit.record(AUDIT, id, "BOARD_INTIMATED", null, Map.of("reference", reference.trim(), "by", String.valueOf(user.userId())));
        return get(id);
    }

    /** Detailed report for the Board as a PDF (kept on the breach); marks the breach REPORTED. */
    @Transactional
    public Breach reportToBoard(Long id, String reference, UserContext user) {
        Breach b = open(id);
        if (b.likelyImpact() == null || b.mitigation() == null) {
            throw new BusinessException("PRV-121", "Fill in the likely impact and the measures taken before the report");
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("b", b);
        m.put("affected", repo.countCustomers(id));
        m.put("generatedAt", clock.instant().atZone(IST).toLocalDateTime().withNano(0));
        DocumentDto doc = documents.generatePdf(OWNER, id, null, "BREACH_REPORT", "privacy_breach_report", m,
                "Breach-Report-" + b.breachNo().replace('/', '-') + ".pdf");
        Instant now = clock.instant();
        repo.reported(id, doc.id(), reference.trim(), now);
        audit.record(AUDIT, id, "BOARD_REPORTED", null, Map.of("reference", reference.trim(), "documentId", doc.id(),
                "late", now.isAfter(b.reportDueAt())));
        return get(id);
    }

    @Transactional(readOnly = true)
    public DocumentApi.DocumentContent report(Long id) {
        Breach b = get(id);
        if (b.boardReportDocId() == null) {
            throw new BusinessException("PRV-121", "No Board report has been prepared for this breach");
        }
        return documents.open(b.boardReportDocId());
    }

    @Transactional
    public Breach close(Long id, String notes, UserContext user) {
        Breach b = get(id);
        if (!"REPORTED".equals(b.status())) {
            throw new BusinessException("PRV-121", "Report the breach to the Board before closing it");
        }
        if (Objects.equals(b.createdBy(), user.userId())) {
            throw new AccessDeniedBusinessException("PRV-109", "The officer who recorded the breach cannot close it (maker-checker)");
        }
        repo.close(id, notes.trim(), user.userId(), clock.instant());
        audit.record(AUDIT, id, "CLOSED", Map.of("status", "REPORTED"), Map.of("status", "CLOSED", "notes", notes.trim()));
        return get(id);
    }

    @Scheduled(cron = "${secureedge.privacy.breach-check-cron:0 0 * * * *}", zone = "Asia/Kolkata")
    void deadlineCheck() {
        try {
            Instant now = clock.instant();
            for (Breach b : repo.reportDueBefore(now.plus(Duration.ofHours(24)))) {
                boolean overdue = now.isAfter(b.reportDueAt());
                notifications.alertOps("Breach " + b.breachNo() + (overdue ? " report OVERDUE" : " report due soon"),
                        "The detailed report to the Data Protection Board " + (overdue ? "was" : "is") + " due by "
                                + b.reportDueAt().atZone(IST).toLocalDateTime() + " IST. Status: " + b.status() + ".");
            }
        } catch (RuntimeException e) {
            log.error("Breach deadline check failed", e);
        }
    }

    private Breach open(Long id) {
        Breach b = get(id);
        if ("CLOSED".equals(b.status())) {
            throw new BusinessException("PRV-121", "The breach is closed");
        }
        return b;
    }

    private static String body(Breach b, String name) {
        return "Dear " + name + ",\n\nWe are writing to tell you about an incident that involved your personal data.\n\n"
                + "What happened: " + b.description() + "\n\nData involved: " + b.dataCategories() + "\n\n"
                + "Possible consequences for you: " + (b.likelyImpact() == null ? "being assessed" : b.likelyImpact()) + "\n\n"
                + "What we have done and are doing: " + (b.mitigation() == null ? "containment is in progress" : b.mitigation())
                + "\n\nWhat you can do: be careful with calls, messages or e-mails asking for your OTP, PIN or passwords; we never"
                + " ask for them.\n\nContact: " + b.contactPerson() + "\n\nReference: " + b.breachNo();
    }

    private static Map<String, Object> map(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put((String) kv[i], kv[i + 1]);
        }
        return m;
    }
}
