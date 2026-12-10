package in.secureedge.lending.los.documentation.service;

import in.secureedge.lending.los.application.api.ApplicationApi;
import in.secureedge.lending.los.application.api.ApplicationSummaryDto;
import in.secureedge.lending.los.application.api.event.ApplicationRejectedEvent;
import in.secureedge.lending.los.documentation.config.BankProperties;
import in.secureedge.lending.los.sanction.api.event.ApplicationSanctionedEvent;
import in.secureedge.lending.platform.audit.api.AuditApi;
import in.secureedge.lending.platform.batch.api.BusinessDateService;
import in.secureedge.lending.platform.common.util.Masking;
import in.secureedge.lending.platform.customer.api.CustomerApi;
import in.secureedge.lending.platform.customer.api.CustomerContact;
import in.secureedge.lending.platform.document.api.DocumentApi;
import in.secureedge.lending.platform.document.api.DocumentDto;
import in.secureedge.lending.platform.integration.api.EmailPort;
import in.secureedge.lending.platform.masters.api.MasterItemDto;
import in.secureedge.lending.platform.masters.api.MastersApi;
import in.secureedge.lending.platform.notification.api.NotificationApi;
import in.secureedge.lending.platform.product.api.ProductApi;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

/**
 * Tells the customer about the credit decision (Blueprint 4.4; RBI Fair Practices Code: the main reason for rejecting a
 * loan application is conveyed in writing).
 *
 * <ul>
 *   <li><b>Rejected</b> (any stage, manual or automatic): a rejection letter PDF with the main reason (from the REJECTION
 *       reason master, never the officer's internal remarks) and the grievance / RBI Ombudsman route is stored on the
 *       application; SMS {@code APPLICATION_REJECTED}; e-mail with the letter attached when the customer has an e-mail.</li>
 *   <li><b>Sanctioned / re-sanctioned</b>: SMS {@code SANCTION_ISSUED}; e-mail with the sanction letter and KFS attached
 *       (called after the documents are generated).</li>
 * </ul>
 * Sent in the customer's language when a Hindi template exists. A failed SMS or e-mail is logged and never undoes the
 * decision; each step is audited.
 */
@Component
@RequiredArgsConstructor
class CustomerDecisionNotifier {

    private static final Logger log = LoggerFactory.getLogger(CustomerDecisionNotifier.class);
    private static final String AUDIT = "LOS_DOCUMENTATION";

    private final ApplicationApi applications;
    private final CustomerApi customers;
    private final ProductApi products;
    private final MastersApi masters;
    private final DocumentApi documents;
    private final NotificationApi notifications;
    private final EmailPort email;
    private final BusinessDateService businessDate;
    private final AuditApi audit;
    private final BankProperties bank;
    private final DocumentationService documentation;

    // ------------------------------------------------------------------ rejection

    @ApplicationModuleListener
    void onRejected(ApplicationRejectedEvent e) {
        try {
            rejected(e);
        } catch (RuntimeException ex) {
            log.error("Rejection communication for {} failed", e.applicationNo(), ex);
        }
    }

    void rejected(ApplicationRejectedEvent e) {
        ApplicationSummaryDto app = applications.findSummary(e.applicationId()).orElseThrow();
        String reason = masters.list("reason-REJECTION").stream().filter(m -> m.code().equals(e.reasonCode()))
                .map(MasterItemDto::label).findFirst().orElse("Does not meet our credit policy");
        var customer = customers.findById(app.primaryCustomerId()).orElseThrow();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("bank", bank);
        m.put("app", app);
        m.put("product", products.findById(app.productId()).orElseThrow());
        m.put("branch", masters.findBranch(app.branchId()).orElseThrow());
        m.put("customer", customer);
        m.put("address", customers.communicationAddress(app.primaryCustomerId()).map(a -> a.singleLine()).orElse(null));
        m.put("reason", reason);
        m.put("date", businessDate.today());
        m.put("fmt", new DocumentationService.Fmt());
        String file = "Application-Decision-" + app.applicationNo().replace('/', '-') + ".pdf";
        DocumentDto letter = documents.generatePdf(DocumentationService.OWNER, app.id(), null, "REJECTION_LETTER",
                "rejection_letter", m, file);

        String language = documentation.languageOf(app.id());
        Optional<CustomerContact> contact = customers.contactFor(app.primaryCustomerId());
        boolean sms = sms(contact, "APPLICATION_REJECTED", Map.of("appNo", app.applicationNo()),
                app.applicationNo() + "/REJECTED", language);
        boolean mail = mail(contact, "Your loan application " + app.applicationNo(),
                "Dear " + customer.name() + ",\n\nThank you for applying to " + bank.name() + ". We regret that we are unable"
                        + " to approve your loan application " + app.applicationNo() + ".\n\nMain reason: " + reason
                        + "\n\nThe attached letter explains the decision and how to raise a grievance if you disagree.\n\n"
                        + grievanceLine() + "\n\n" + bank.name(),
                app.applicationNo() + "/REJECTED", List.of(letter));
        record(app.id(), "REJECTION_COMMUNICATED", Map.of("reasonCode", e.reasonCode(), "letterId", letter.id(), "sms", sms,
                "email", mail));
    }

    // ------------------------------------------------------------------ sanction

    /** After the sanction letter / KFS are generated for this (re-)sanction. */
    void sanctioned(ApplicationSanctionedEvent e) {
        try {
            ApplicationSummaryDto app = applications.findSummary(e.applicationId()).orElseThrow();
            var customer = customers.findById(app.primaryCustomerId()).orElseThrow();
            Map<String, String> params = Map.of("appNo", app.applicationNo(),
                    "amount", e.amount().setScale(0, RoundingMode.HALF_UP).toPlainString(),
                    "roi", e.roi().stripTrailingZeros().toPlainString(), "tenure", String.valueOf(e.tenureMonths()));
            String ref = app.applicationNo() + "/" + e.sanctionNo() + "/SANCTIONED";
            Optional<CustomerContact> contact = customers.contactFor(app.primaryCustomerId());
            boolean sms = sms(contact, "SANCTION_ISSUED", params, ref, documentation.languageOf(app.id()));
            List<DocumentDto> attach = latest(app.id(), Set.of("SANCTION_LETTER", "KFS"));
            boolean mail = mail(contact, "Your loan " + app.applicationNo() + " is sanctioned",
                    "Dear " + customer.name() + ",\n\nYour loan application " + app.applicationNo() + " is sanctioned for Rs "
                            + inr(e.amount()) + " at " + e.roi().stripTrailingZeros().toPlainString() + "% for "
                            + e.tenureMonths() + " months (EMI Rs " + inr(e.emi()) + ").\n\nThe sanction letter and the Key"
                            + " Fact Statement are attached. Please read the Key Fact Statement before you accept the loan;"
                            + " your branch will take your acceptance.\n\n" + grievanceLine() + "\n\n" + bank.name(),
                    ref, attach);
            record(app.id(), "SANCTION_COMMUNICATED", Map.of("sanctionNo", e.sanctionNo(), "resanction", e.resanction(),
                    "sms", sms, "email", mail));
        } catch (RuntimeException ex) {
            log.error("Sanction communication for application {} failed", e.applicationId(), ex);
        }
    }

    // ------------------------------------------------------------------ helpers

    private boolean sms(Optional<CustomerContact> contact, String template, Map<String, String> params, String ref,
            String language) {
        String mobile = contact.map(CustomerContact::mobile).orElse(null);
        if (mobile == null || mobile.isBlank() || !notifications.hasSmsTemplate(template)) {
            return false;
        }
        try {
            notifications.sendSms(mobile, template, params, Set.of(), ref, language);
            return true;
        } catch (RuntimeException ex) {
            log.warn("SMS {} to {} not sent: {}", template, Masking.last4(mobile), ex.getMessage());
            return false;
        }
    }

    private boolean mail(Optional<CustomerContact> contact, String subject, String body, String ref, List<DocumentDto> docs) {
        String to = contact.map(CustomerContact::email).orElse(null);
        if (to == null || to.isBlank()) {
            return false;
        }
        try {
            List<EmailPort.Attachment> files = new ArrayList<>();
            for (DocumentDto d : docs) {
                var c = documents.open(d.id());
                files.add(new EmailPort.Attachment(c.fileName(), c.contentType(), c.content()));
            }
            email.send(to, subject, body, ref, files);
            return true;
        } catch (RuntimeException ex) {
            log.warn("E-mail {} to {} not sent: {}", ref, Masking.email(to), ex.getMessage());
            return false;
        }
    }

    /** The newest document of each type. */
    private List<DocumentDto> latest(Long appId, Set<String> types) {
        Map<String, DocumentDto> out = new LinkedHashMap<>();
        documents.list(DocumentationService.OWNER, appId).stream().filter(d -> types.contains(d.docType()))
                .sorted(Comparator.comparing(DocumentDto::id)).forEach(d -> out.put(d.docType(), d));
        return List.copyOf(out.values());
    }

    private String grievanceLine() {
        return "Grievance Redressal Officer: " + bank.grievanceOfficer() + ", " + bank.grievancePhone() + ", "
                + bank.grievanceEmail();
    }

    private static String inr(BigDecimal v) {
        return new in.secureedge.lending.platform.common.finance.IndianFormat().inr(v);
    }

    private void record(Long appId, String action, Map<String, Object> value) {
        Map<String, Object> v = new LinkedHashMap<>(value);
        v.put("applicationId", appId);
        audit.record(AUDIT, appId, action, null, v);
    }
}
