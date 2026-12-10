package in.secureedge.lending.los.application.service;

import in.secureedge.lending.los.application.api.event.ApplicationRejectedEvent;
import in.secureedge.lending.los.application.api.event.ApplicationStatusChangedEvent;
import in.secureedge.lending.los.application.api.event.ApplicationSubmittedEvent;
import in.secureedge.lending.los.application.dto.Commands.AddApplicant;
import in.secureedge.lending.los.application.dto.Commands.Cancel;
import in.secureedge.lending.los.application.dto.Commands.CreateApplication;
import in.secureedge.lending.los.application.dto.Commands.PersonData;
import in.secureedge.lending.los.application.dto.Commands.UpdateDraft;
import in.secureedge.lending.los.application.model.Applicant;
import in.secureedge.lending.los.application.enums.ApplicantRole;
import in.secureedge.lending.los.application.model.ApplicationStateMachine;
import in.secureedge.lending.los.application.enums.ApplicationStatus;
import in.secureedge.lending.los.application.enums.Channel;
import in.secureedge.lending.los.application.model.EmploymentIncome;
import in.secureedge.lending.los.application.model.LoanApplication;
import in.secureedge.lending.los.application.repository.LoanApplicationRepository;
import in.secureedge.lending.los.application.client.ApplicationNumberGenerator;
import in.secureedge.lending.platform.audit.api.AuditApi;
import in.secureedge.lending.platform.batch.api.BusinessDateService;
import in.secureedge.lending.platform.common.security.UserContext;
import in.secureedge.lending.platform.common.exception.BusinessException;
import in.secureedge.lending.platform.common.exception.NotFoundException;
import in.secureedge.lending.platform.customer.api.CustomerApi;
import in.secureedge.lending.platform.customer.api.IndividualCustomerData;
import in.secureedge.lending.platform.masters.api.BranchDto;
import in.secureedge.lending.platform.masters.api.MastersApi;
import in.secureedge.lending.platform.product.api.ProductApi;
import in.secureedge.lending.platform.product.api.ProductDto;
import in.secureedge.lending.platform.security.api.DataScopeService;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.Period;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Use-cases for LOS stage 1 (Blueprint 4.1): create draft, auto-save, add/remove co-applicant or
 * guarantor, submit (DRAFT -> SUBMITTED -> KYC_PENDING) and cancel.
 *
 * <p>Every method: checks data scope, validates against product config, writes audit, publishes
 * events. {@code @Transactional} lives here only (Blueprint 7.4 rule 3).
 */
@Service
@RequiredArgsConstructor
public class ApplicationService {

    private static final String AUDIT_ENTITY = "LOS_APPLICATION";
    private static final int MIN_APPLICANT_AGE = 18;

    private final LoanApplicationRepository applications;
    private final ApplicationNumberGenerator numbers;
    private final ProductApi products;
    private final MastersApi masters;
    private final CustomerApi customers;
    private final DataScopeService dataScope;
    private final BusinessDateService businessDate;
    private final AuditApi audit;
    private final ApplicationEventPublisher events;
    private final ApplicationViewMapper mapper;

    @Transactional
    public Long create(CreateApplication cmd, UserContext user) {
        LocalDate today = businessDate.today();
        BranchDto branch = masters.findBranchByCode(cmd.branchCode())
                .orElseThrow(() -> new BusinessException(LosErrors.UNKNOWN_BRANCH, "Unknown branch " + cmd.branchCode()));
        dataScope.assertBranchAccess(user, branch.id());
        ProductDto product = effectiveProduct(cmd.productCode(), today);
        validateLoanTerms(product, cmd.requestedAmount(), cmd.tenureMonths(), cmd.purpose());
        PersonData p = cmd.primaryApplicant();
        validateAge(p.dob(), today);

        if (p.address() != null) {
            assertLendableArea(p.address().pincode());
        }
        Long customerId = customers.findOrCreateIndividual(toCustomer(p));
        assertNoOpenDuplicate(customerId, product.code(), null);
        saveAddress(customerId, p);

        LoanApplication app = LoanApplication.draft(numbers.next(branch.code(), today), Channel.valueOf(cmd.channel()),
                product.id(), product.code(), branch.id(), user.userId(), cmd.requestedAmount(), cmd.tenureMonths(),
                cmd.purpose(), today, customerId, p.name().trim(), Instant.now());
        app.primaryApplicant().setEmployment(employmentType(p.employmentType()), p.employer(), p.monthlyIncome());
        applications.save(app);

        audit.record(AUDIT_ENTITY, app.getId(), "CREATE", null, mapper.auditSnapshot(app));
        return app.getId();
    }

    @Transactional
    public void updateDraft(Long id, UpdateDraft cmd, UserContext user) {
        LoanApplication app = loadForUpdate(id, user);
        Map<String, Object> before = mapper.auditSnapshot(app);
        ProductDto product = effectiveProduct(cmd.productCode(), businessDate.today());
        validateLoanTerms(product, cmd.requestedAmount(), cmd.tenureMonths(), cmd.purpose());
        if (!product.code().equals(app.getProductCode())) {
            assertNoOpenDuplicate(app.getPrimaryCustomerId(), product.code(), app.getId());
        }
        app.updateLoanDetails(product.id(), product.code(), cmd.requestedAmount(), cmd.tenureMonths(), cmd.purpose());
        app.primaryApplicant().setEmployment(employmentType(cmd.employmentType()), cmd.employer(), cmd.monthlyIncome());
        audit.record(AUDIT_ENTITY, app.getId(), "UPDATE_DRAFT", before, mapper.auditSnapshot(app));
    }

    @Transactional
    public Long addApplicant(Long id, AddApplicant cmd, UserContext user) {
        LoanApplication app = loadForUpdate(id, user);
        PersonData p = cmd.person();
        validateAge(p.dob(), businessDate.today());
        Long customerId = customers.findOrCreateIndividual(toCustomer(p));
        saveAddress(customerId, p);
        Applicant applicant = app.addApplicant(customerId, ApplicantRole.valueOf(cmd.role()), cmd.relationship(),
                p.name().trim(), cmd.incomeConsidered());
        applicant.setEmployment(employmentType(p.employmentType()), p.employer(), p.monthlyIncome());
        applications.flush();
        audit.record(AUDIT_ENTITY, app.getId(), "ADD_APPLICANT", null,
                Map.of("applicantId", applicant.getId(), "role", cmd.role(), "customerId", customerId));
        return applicant.getId();
    }

    @Transactional
    public void removeApplicant(Long id, Long applicantId, UserContext user) {
        LoanApplication app = loadForUpdate(id, user);
        app.removeApplicant(applicantId);
        audit.record(AUDIT_ENTITY, app.getId(), "REMOVE_APPLICANT", Map.of("applicantId", applicantId), null);
    }

    /**
     * DRAFT -> SUBMITTED -> KYC_PENDING. Re-validates everything because product config or the
     * business date may have changed since the draft was saved.
     */
    @Transactional
    public void submit(Long id, UserContext user) {
        LoanApplication app = loadForUpdate(id, user);
        if (app.getStatus() != ApplicationStatus.DRAFT) {
            throw new BusinessException("LOS-110", "Only draft applications can be submitted");
        }
        ProductDto product = effectiveProduct(app.getProductCode(), businessDate.today());
        validateLoanTerms(product, app.getRequestedAmount(), app.getTenureMonths(), app.getPurpose());
        EmploymentIncome income = app.primaryApplicant().getEmployment();
        if (income == null || income.getMonthlyIncome() == null || income.getMonthlyIncome().signum() <= 0) {
            throw new BusinessException(LosErrors.INCOMPLETE_APPLICATION,
                    "Primary applicant's employment type and monthly income are required");
        }
        assertNoOpenDuplicate(app.getPrimaryCustomerId(), app.getProductCode(), app.getId());
        // task 38: letters, field visits and bureau reporting need the borrower's address; area rules apply
        var address = customers.communicationAddress(app.getPrimaryCustomerId())
                .orElseThrow(() -> new BusinessException(LosErrors.ADDRESS_REQUIRED,
                        "Primary applicant's current address is required before submission"));
        assertLendableArea(address.pincode());

        Instant now = Instant.now();
        move(app, ApplicationStatus.SUBMITTED, "SUBMIT", user.userId(), null, now);
        move(app, ApplicationStatus.KYC_PENDING, "AUTO_KYC_PENDING", null, null, now);
        audit.record(AUDIT_ENTITY, app.getId(), "SUBMIT", Map.of("status", "DRAFT"),
                Map.of("status", app.getStatus().name()));
        events.publishEvent(new ApplicationSubmittedEvent(app.getId(), app.getApplicationNo(), app.getProductCode(),
                app.getBranchId(), app.getPrimaryCustomerId()));
    }

    @Transactional
    public void cancel(Long id, Cancel cmd, UserContext user) {
        LoanApplication app = loadForUpdate(id, user);
        if (!masters.isActiveReasonCode("CANCELLATION", cmd.reasonCode())) {
            throw new BusinessException(LosErrors.INVALID_REASON, "Select a valid cancellation reason");
        }
        ApplicationStatus from = app.getStatus();
        app.recordCancelReason(cmd.reasonCode());
        move(app, ApplicationStatus.CANCELLED, "CANCEL", user.userId(), cmd.remarks(), Instant.now());
        audit.record(AUDIT_ENTITY, app.getId(), "CANCEL", Map.of("status", from.name()),
                Map.of("status", "CANCELLED", "reasonCode", cmd.reasonCode()));
    }

    /** System cancellation of an untouched draft (StaleDraftJob); no user scope - audited as SYSTEM. */
    @Transactional
    public void cancelStaleDraft(Long id, int days) {
        LoanApplication app = applications.findByIdForUpdate(id).orElseThrow();
        if (app.getStatus() != ApplicationStatus.DRAFT) {
            return;
        }
        app.recordCancelReason("STALE_DRAFT");
        move(app, ApplicationStatus.CANCELLED, "CANCEL", null, "Draft not submitted within " + days + " days", Instant.now());
        audit.record(AUDIT_ENTITY, app.getId(), "CANCEL", Map.of("status", "DRAFT"),
                Map.of("status", "CANCELLED", "reasonCode", "STALE_DRAFT", "by", "SYSTEM"));
    }

    /** KYC_PENDING -> KYC_VERIFIED (officer) -> DOCS_PENDING (system). Called by los.kyc via ApplicationApi. */
    @Transactional
    public void completeKyc(Long id, UserContext user, String remarks) {
        LoanApplication app = loadForUpdate(id, user);
        if (app.getStatus() != ApplicationStatus.KYC_PENDING) {
            throw new BusinessException("LOS-121", "KYC can only be completed while the application is KYC pending");
        }
        Instant now = Instant.now();
        move(app, ApplicationStatus.KYC_VERIFIED, "KYC_COMPLETE", user.userId(), remarks, now);
        move(app, ApplicationStatus.DOCS_PENDING, "AUTO_DOCS_PENDING", null, null, now);
        audit.record(AUDIT_ENTITY, app.getId(), "KYC_COMPLETE", Map.of("status", "KYC_PENDING"),
                Map.of("status", app.getStatus().name()));
    }

    /** DOCS_PENDING -> CREDIT_ASSESSMENT ("mandatory documents verified", Blueprint 4.3). */
    @Transactional
    public void completeDocuments(Long id, UserContext user, String remarks) {
        LoanApplication app = loadForUpdate(id, user);
        if (app.getStatus() != ApplicationStatus.DOCS_PENDING) {
            throw new BusinessException("LOS-122", "Documents can only be completed in the documents stage");
        }
        move(app, ApplicationStatus.CREDIT_ASSESSMENT, "DOCS_COMPLETE", user.userId(), remarks, Instant.now());
        audit.record(AUDIT_ENTITY, app.getId(), "DOCS_COMPLETE", Map.of("status", "DOCS_PENDING"),
                Map.of("status", "CREDIT_ASSESSMENT"));
    }

    /** CREDIT_ASSESSMENT -> UNDERWRITING (bureau + eligibility done, Blueprint 4.3). */
    @Transactional
    public void completeCreditAssessment(Long id, UserContext user, String remarks) {
        LoanApplication app = loadForUpdate(id, user);
        if (app.getStatus() != ApplicationStatus.CREDIT_ASSESSMENT) {
            throw new BusinessException("LOS-123", "Application is not in credit assessment");
        }
        move(app, ApplicationStatus.UNDERWRITING, "CREDIT_COMPLETE", user.userId(), remarks, Instant.now());
        audit.record(AUDIT_ENTITY, app.getId(), "CREDIT_COMPLETE", Map.of("status", "CREDIT_ASSESSMENT"),
                Map.of("status", "UNDERWRITING"));
    }

    /** Guarded transition used by later stages (see ApplicationApi.moveStage). */
    @Transactional
    public void moveStage(Long id, String expectedFrom, String to, String action, String remarks, UserContext user) {
        LoanApplication app = loadForUpdate(id, user);
        if (!app.getStatus().name().equals(expectedFrom)) {
            throw new BusinessException("LOS-120", "Application is " + app.getStatus() + ", expected " + expectedFrom);
        }
        move(app, ApplicationStatus.valueOf(to), action, user.userId(), remarks, Instant.now());
        audit.record(AUDIT_ENTITY, app.getId(), action, Map.of("status", expectedFrom), Map.of("status", to));
    }

    /** Rejection from any stage the state machine allows (e.g. KYC_PENDING, CREDIT_ASSESSMENT ...). */
    @Transactional
    public void reject(Long id, String reasonCode, String remarks, UserContext user) {
        LoanApplication app = loadForUpdate(id, user);
        if (!masters.isActiveReasonCode("REJECTION", reasonCode)) {
            throw new BusinessException(LosErrors.INVALID_REASON, "Select a valid rejection reason");
        }
        ApplicationStatus from = app.getStatus();
        app.recordRejectionReason(reasonCode);
        move(app, ApplicationStatus.REJECTED, "REJECT", user.userId(), remarks, Instant.now());
        audit.record(AUDIT_ENTITY, app.getId(), "REJECT", Map.of("status", from.name()),
                Map.of("status", "REJECTED", "reasonCode", reasonCode, "stage", from.name()));
        events.publishEvent(new ApplicationRejectedEvent(app.getId(), app.getApplicationNo(), reasonCode, from.name(),
                user.userId()));
    }

    // ------------------------------------------------------------------ helpers

    private void move(LoanApplication app, ApplicationStatus to, String action, Long userId, String remarks,
            Instant now) {
        ApplicationStatus from = ApplicationStateMachine.transition(app, to, action, userId, remarks, now);
        events.publishEvent(new ApplicationStatusChangedEvent(app.getId(), from.name(), to.name(), action, userId, now));
    }

    private LoanApplication loadForUpdate(Long id, UserContext user) {
        LoanApplication app = applications.findByIdForUpdate(id)
                .orElseThrow(() -> new NotFoundException(LosErrors.NOT_FOUND, "Application not found"));
        boolean visible = user.hasPermission(LosPermissions.VIEW_BRANCH)
                ? dataScope.canAccessBranch(user, app.getBranchId())
                : app.getSourcedBy().equals(user.userId());
        if (!visible) {
            // Out-of-scope records look like missing ones: do not reveal they exist.
            throw new NotFoundException(LosErrors.NOT_FOUND, "Application not found");
        }
        return app;
    }

    private ProductDto effectiveProduct(String code, LocalDate onDate) {
        return products.findEffective(code, onDate).orElseThrow(() -> new BusinessException(
                LosErrors.PRODUCT_NOT_AVAILABLE, "Product " + code + " is not available on " + onDate));
    }

    private void validateLoanTerms(ProductDto product, BigDecimal amount, int tenure, String purpose) {
        if (amount.compareTo(product.minAmount()) < 0 || amount.compareTo(product.maxAmount()) > 0) {
            throw new BusinessException(LosErrors.AMOUNT_OUT_OF_RANGE, "Amount must be between "
                    + product.minAmount().toPlainString() + " and " + product.maxAmount().toPlainString());
        }
        if (tenure < product.minTenureMonths() || tenure > product.maxTenureMonths()) {
            throw new BusinessException(LosErrors.TENURE_OUT_OF_RANGE, "Tenure must be between "
                    + product.minTenureMonths() + " and " + product.maxTenureMonths() + " months");
        }
        if (!masters.isActiveLookup("LOAN_PURPOSE", purpose)) {
            throw new BusinessException(LosErrors.INVALID_PURPOSE, "Select a valid loan purpose");
        }
    }

    private static void validateAge(LocalDate dob, LocalDate today) {
        if (dob == null || Period.between(dob, today).getYears() < MIN_APPLICANT_AGE) {
            throw new BusinessException(LosErrors.APPLICANT_AGE, "Applicant must be at least 18 years old");
        }
    }

    private void assertNoOpenDuplicate(Long customerId, String productCode, Long excludeId) {
        applications.findOpenDuplicate(customerId, productCode, ApplicationStatus.finalStatuses(), excludeId)
                .ifPresent(no -> {
                    throw new BusinessException(LosErrors.DUPLICATE_APPLICATION,
                            "An open application " + no + " already exists for this PAN and product");
                });
    }

    private static EmploymentIncome.Type employmentType(String value) {
        return value == null || value.isBlank() ? null : EmploymentIncome.Type.valueOf(value);
    }

    /** Task 38: a negative-area or non-serviceable pincode is turned away before any cost is incurred. */
    private void assertLendableArea(String pincode) {
        masters.findPincode(pincode).ifPresent(pin -> {
            if (pin.negativeArea()) {
                throw new BusinessException(LosErrors.NEGATIVE_AREA, "Pincode " + pin.pincode()
                        + " is a negative area for the bank - new applications are not accepted");
            }
            if (!pin.serviceable()) {
                throw new BusinessException(LosErrors.NOT_SERVICEABLE, "Pincode " + pin.pincode()
                        + " is outside the bank's service area");
            }
        });
    }

    /** The address given on the application becomes (or updates) the customer's CURRENT address. */
    private void saveAddress(Long customerId, PersonData p) {
        if (p.address() != null) {
            customers.saveAddress(customerId, p.address(), "Given on a loan application");
        }
    }

    private static IndividualCustomerData toCustomer(PersonData p) {
        return new IndividualCustomerData(p.name(), p.dob(), p.pan(), p.mobile(), p.email());
    }
}
