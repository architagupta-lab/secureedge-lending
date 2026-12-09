package in.secureedge.lending.los.predisbursal.service;

import in.secureedge.lending.los.application.api.ApplicationApi;
import in.secureedge.lending.los.application.api.ApplicationSummaryDto;
import in.secureedge.lending.los.documentation.api.DocumentationApi;
import in.secureedge.lending.los.kyc.api.KycApi;
import in.secureedge.lending.los.predisbursal.api.event.ApplicationReadyForDisbursalEvent;
import in.secureedge.lending.los.sanction.api.SanctionApi;
import in.secureedge.lending.los.sanction.api.SanctionApi.SanctionTerms;
import in.secureedge.lending.platform.audit.api.AuditApi;
import in.secureedge.lending.platform.batch.api.BusinessDateService;
import in.secureedge.lending.platform.common.security.UserContext;
import in.secureedge.lending.platform.common.exception.AccessDeniedBusinessException;
import in.secureedge.lending.platform.common.exception.BusinessException;
import in.secureedge.lending.platform.workflow.api.TaskApi;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Pre-disbursal checklist and the READY_FOR_DISBURSAL handoff (LOS stage 8). */
@Service
@RequiredArgsConstructor
public class PreDisbursalService {

    private static final String STAGE = "PRE_DISBURSAL_CHECK";

    private final ApplicationApi applications;
    private final SanctionApi sanctions;
    private final DocumentationApi documentation;
    private final KycApi kyc;
    private final TaskApi tasks;
    private final BusinessDateService businessDate;
    private final AuditApi audit;
    private final ApplicationEventPublisher events;

    public record Check(String code, String label, boolean passed, String detail) {
    }

    public record Summary(Long applicationId, String applicationStatus, List<Check> checks,
            List<SanctionApi.Condition> conditions, boolean ready, boolean canClear, boolean canMarkReady) {
    }

    @Transactional(readOnly = true)
    public Summary summary(Long appId, UserContext user) {
        ApplicationSummaryDto app = applications.getVisible(appId, user);
        List<Check> checks = checks(app);
        List<SanctionApi.Condition> conditions = sanctions.currentSanction(appId).map(SanctionTerms::conditions)
                .orElse(List.of());
        boolean stage = STAGE.equals(app.status());
        boolean ready = checks.stream().allMatch(Check::passed);
        return new Summary(appId, app.status(), checks, conditions, ready,
                stage && user.hasPermission("LOS_PREDISB:CLEAR"),
                stage && ready && user.hasPermission("LOS_PREDISB:READY") && !Objects.equals(app.createdBy(), user.userId()));
    }

    @Transactional
    public void clearCondition(Long appId, Long conditionId, String remarks, UserContext user) {
        ApplicationSummaryDto app = applications.getVisible(appId, user);
        require(STAGE.equals(app.status()), "PDC-100", "Conditions are cleared in the pre-disbursal stage");
        sanctions.clearCondition(appId, conditionId, user.userId(), remarks);
    }

    /** Ops final check -> LMS handoff (Blueprint 9.2 /ready-for-disbursal). */
    @Transactional
    public void markReady(Long appId, UserContext user) {
        ApplicationSummaryDto app = applications.getVisible(appId, user);
        require(STAGE.equals(app.status()), "PDC-100", "Application is not in the pre-disbursal stage");
        if (Objects.equals(app.createdBy(), user.userId())) {
            throw new AccessDeniedBusinessException("PDC-102", "Maker-checker: the maker cannot release the case");
        }
        List<String> failing = checks(app).stream().filter(c -> !c.passed()).map(Check::label).toList();
        require(failing.isEmpty(), "PDC-101", "Not ready: " + String.join(", ", failing));
        SanctionTerms t = sanctions.currentSanction(appId).orElseThrow();
        DocumentationApi.Status d = documentation.status(appId);
        applications.moveStage(appId, STAGE, "READY_FOR_DISBURSAL", "READY_FOR_DISBURSAL", null, user);
        tasks.open("LOS_APPLICATION", appId, app.applicationNo(), "READY_FOR_DISBURSAL", "OPERATIONS", null,
                app.branchId(), "Disburse " + t.sanctionNo());
        events.publishEvent(new ApplicationReadyForDisbursalEvent(appId, app.applicationNo(), app.primaryCustomerId(),
                app.branchId(), app.productId(), app.productCode(), t.sanctionId(), t.sanctionNo(), t.amount(), t.roi(),
                t.tenureMonths(), t.emi(), t.processingFee(), t.feeGst(), d.mandateType(), d.umrn()));
        audit.record("LOS_PREDISBURSAL", appId, "READY_FOR_DISBURSAL", null, Map.of("sanctionNo", t.sanctionNo(),
                "amount", t.amount(), "umrn", String.valueOf(d.umrn())));
    }

    private List<Check> checks(ApplicationSummaryDto app) {
        List<Check> out = new ArrayList<>();
        var sanction = sanctions.currentSanction(app.id());
        out.add(new Check("SANCTION", "Sanction accepted by customer",
                sanction.map(s -> "ACCEPTED".equals(s.status())).orElse(false),
                sanction.map(s -> s.sanctionNo() + " (" + s.status() + ")").orElse("none")));
        DocumentationApi.Status d = documentation.status(app.id());
        out.add(new Check("KFS", "KFS accepted before signing", d.kfsAccepted(),
                d.kfsAcceptedAt() == null ? "-" : d.kfsAcceptedAt().toString()));
        out.add(new Check("ESIGN", "Loan agreement eSigned", d.agreementSigned(), d.agreementSigned() ? "signed" : "pending"));
        out.add(new Check("DP_NOTE", "DP note signed (part of the eSign pack)", d.dpNoteSigned(),
                d.dpNoteSigned() ? "signed" : d.agreementSigned() ? "not in the signed pack - regenerate documents" : "pending"));
        out.add(new Check("MANDATE", "Repayment mandate active", d.mandateActive(),
                d.umrn() == null ? "not registered" : d.mandateType() + " " + d.umrn()));
        var account = kyc.verifiedBankAccount(app.id());
        out.add(new Check("BENEFICIARY", "Borrower's bank account verified (disbursal only to borrower)",
                account.isPresent(), account.map(a -> "verified").orElse("no verified account")));
        long open = sanction.map(s -> s.conditions().stream()
                .filter(c -> "PRE_DISBURSAL".equals(c.type()) && "OPEN".equals(c.status())).count()).orElse(0L);
        out.add(new Check("CONDITIONS", "Pre-disbursal conditions cleared", open == 0, open + " open"));
        return out;
    }

    private static void require(boolean ok, String code, String msg) {
        if (!ok) {
            throw new BusinessException(code, msg);
        }
    }
}
