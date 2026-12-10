package in.secureedge.lending.lms.disbursal.service;

import in.secureedge.lending.lms.disbursal.model.Disbursal;
import in.secureedge.lending.lms.disbursal.repository.DisbursalRepository;
import in.secureedge.lending.lms.loanaccount.api.LoanAccountApi;
import in.secureedge.lending.lms.loanaccount.api.LoanAccountApi.LoanView;
import in.secureedge.lending.los.application.api.ApplicationApi;
import in.secureedge.lending.platform.audit.api.AuditApi;
import in.secureedge.lending.platform.batch.api.BusinessDateService;
import in.secureedge.lending.platform.common.security.UserContext;
import in.secureedge.lending.platform.common.util.Masking;
import in.secureedge.lending.platform.customer.api.CustomerApi;
import in.secureedge.lending.platform.integration.api.CbsPort;
import in.secureedge.lending.platform.integration.api.OutboxHandler;
import in.secureedge.lending.platform.communication.api.CommunicationApi;
import in.secureedge.lending.platform.document.api.DocumentApi;
import in.secureedge.lending.platform.workflow.api.TaskApi;
import java.util.Locale;
import java.util.Map;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Outbox handler for CBS_DISBURSE: the actual payout, booking and LOS update (at-least-once, idempotent). */
@Component
@RequiredArgsConstructor
class CbsDisbursalHandler implements OutboxHandler {

    static final String EVENT = "CBS_DISBURSE";
    private static final String AUDIT = "LMS_DISBURSAL";

    private final DisbursalRepository disbursals;
    private final LoanAccountApi loans;
    private final in.secureedge.lending.lms.charges.api.ChargeApi charges;
    private final ApplicationApi applications;
    private final CustomerApi customers;
    private final CbsPort cbs;
    private final TaskApi tasks;
    private final CommunicationApi communication;
    private final DocumentApi documents;
    private final BusinessDateService businessDate;
    private final AuditApi audit;

    @Override
    public String eventType() {
        return EVENT;
    }

    /** Idempotent: re-delivery after success is a no-op; CBS de-duplicates on the reference "DSB-{id}". */
    @Override
    @Transactional
    public void handle(Long disbursalId, String payloadJson, int attempt) {
        Disbursal d = disbursals.findById(disbursalId).orElseThrow();
        if (!"INITIATED".equals(d.getStatus())) {
            return;
        }
        LoanView loan = loans.lockForUpdate(d.getLoanAccountId());
        String cbsAccount = loan.cbsAccountNo();
        if (cbsAccount == null) {
            String cif = customers.findById(loan.customerId()).orElseThrow().cifNo();
            cbsAccount = cbs.ensureLoanAccount(loan.loanNo(), cif, loan.productCode(), loan.sanctionedAmount());
            loans.setCbsAccount(loan.id(), cbsAccount);
        }
        String utr = cbs.disburse(cbsAccount, d.netAmount(), d.getBeneficiaryAccount(), d.getIfsc(), d.getMode(),
                "DSB-" + d.getId());
        var today = businessDate.today();
        d.succeeded(utr, today);
        boolean active = loans.bookDisbursal(loan.id(), d.getAmount(), d.getDeductedFee(), d.getDeductedGst(), today,
                String.valueOf(d.getId()));
        if (active) {
            // task 32: charges levied at disbursal on the product's schedule (stamp duty, CERSAI ...), once per loan
            charges.levyAt("DISBURSAL", loan.id(), loan.productCode(), "DSB:" + loan.id(), loan.sanctionedAmount(), today);
        }
        audit.record(AUDIT, d.getId(), "SUCCESS", null, Map.of("utr", utr, "attempt", attempt, "loanNo", loan.loanNo()));
        var app = applications.findSummary(loan.applicationId()).orElseThrow();
        if ("READY_FOR_DISBURSAL".equals(app.status())) {
            applications.moveStage(app.id(), "READY_FOR_DISBURSAL", "DISBURSED", "DISBURSED",
                    "Loan " + loan.loanNo() + " UTR " + utr, UserContext.system());
            tasks.close("LOS_APPLICATION", app.id(), "DISBURSED", null);
        }
        if (active) {
            // Blueprint 16.4 disbursal day: SMS + WhatsApp + e-mail welcome with the KFS copy and schedule dates
            List<Long> kfs = documents.list("LOS_APPLICATION", loan.applicationId()).stream()
                    .filter(x -> "KFS".equals(x.docType())).map(x -> x.id()).max(Long::compare).stream().toList();
            communication.onEvent(CommunicationApi.Trigger.DISBURSAL, loans.communicationFacts(loan.id(), today)
                    .with(Map.of("amount", d.netAmount().toPlainString(), "last4", Masking.last4(d.getBeneficiaryAccount())
                            .replaceAll("X", "").toUpperCase(Locale.ROOT))).withAttachments(kfs), "DSB-" + d.getId());
        }
    }

    @Override
    @Transactional
    public void onGiveUp(Long disbursalId, String payloadJson, String lastError) {
        Disbursal d = disbursals.findById(disbursalId).orElseThrow();
        if (!"INITIATED".equals(d.getStatus())) {
            return;
        }
        d.failed(lastError);
        LoanView loan = loans.find(d.getLoanAccountId()).orElseThrow();
        tasks.open("LMS_LOAN", loan.id(), loan.loanNo(), "DISBURSAL_FAILED", "OPERATIONS", null, loan.branchId(),
                "Disbursal tranche " + d.getTrancheNo() + " failed: " + lastError);
        audit.recordSecurityEvent(AUDIT, d.getId(), "FAILED", Map.of("reason", String.valueOf(lastError)));
    }

}
