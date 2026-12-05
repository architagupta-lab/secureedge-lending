package in.secureedge.lending.los.application.model;

import in.secureedge.lending.los.application.enums.ApplicantRole;
import in.secureedge.lending.los.application.enums.ApplicationStatus;
import in.secureedge.lending.los.application.enums.Channel;

import in.secureedge.lending.platform.common.exception.BusinessException;
import in.secureedge.lending.platform.common.model.AuditableEntity;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import lombok.Getter;

/**
 * Aggregate root of a loan application (los_application). All changes go through methods here;
 * there are no public setters. Product and branch are referenced by id (other modules).
 */
@Getter
@Entity
@Table(name = "los_application")
public class LoanApplication extends AuditableEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "application_no", nullable = false, unique = true, updatable = false)
    private String applicationNo;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false)
    private Channel channel;

    @Column(name = "product_id", nullable = false)
    private Long productId;

    @Column(name = "product_code", nullable = false)
    private String productCode;

    @Column(name = "branch_id", nullable = false, updatable = false)
    private Long branchId;

    @Column(name = "sourced_by", nullable = false, updatable = false)
    private Long sourcedBy;

    @Column(name = "primary_customer_id", nullable = false, updatable = false)
    private Long primaryCustomerId;

    @Column(name = "primary_applicant_name", nullable = false)
    private String primaryApplicantName;

    @Column(name = "requested_amount", nullable = false)
    private BigDecimal requestedAmount;

    @Column(name = "tenure_months", nullable = false)
    private int tenureMonths;

    @Column(nullable = false)
    private String purpose;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private ApplicationStatus status;

    @Column(name = "stage_entered_at", nullable = false)
    private Instant stageEnteredAt;

    /** Business date on which the application was created. */
    @Column(name = "application_date", nullable = false, updatable = false)
    private LocalDate applicationDate;

    @Column(name = "submitted_at")
    private Instant submittedAt;

    @Column(name = "cancel_reason_code")
    private String cancelReasonCode;

    @Column(name = "rejection_reason_code")
    private String rejectionReasonCode;

    @OneToMany(mappedBy = "application", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("id")
    private List<Applicant> applicants = new ArrayList<>();

    @OneToMany(mappedBy = "application", cascade = CascadeType.ALL)
    @OrderBy("id")
    private List<StatusHistory> history = new ArrayList<>();

    protected LoanApplication() {
    }

    /** Creates a DRAFT with its primary applicant and the first history row. */
    public static LoanApplication draft(String applicationNo, Channel channel, Long productId, String productCode,
            Long branchId, Long sourcedBy, BigDecimal requestedAmount, int tenureMonths, String purpose,
            LocalDate businessDate, Long primaryCustomerId, String primaryName, Instant now) {
        LoanApplication a = new LoanApplication();
        a.applicationNo = applicationNo;
        a.channel = channel;
        a.productId = productId;
        a.productCode = productCode;
        a.branchId = branchId;
        a.sourcedBy = sourcedBy;
        a.requestedAmount = requestedAmount;
        a.tenureMonths = tenureMonths;
        a.purpose = purpose;
        a.applicationDate = businessDate;
        a.primaryCustomerId = primaryCustomerId;
        a.primaryApplicantName = primaryName;
        a.status = ApplicationStatus.DRAFT;
        a.stageEnteredAt = now;
        a.applicants.add(new Applicant(a, primaryCustomerId, ApplicantRole.PRIMARY, null, primaryName, true));
        a.history.add(new StatusHistory(a, null, ApplicationStatus.DRAFT, "CREATE", sourcedBy, null, null, now));
        return a;
    }

    public Applicant primaryApplicant() {
        return applicants.stream().filter(x -> x.getRole() == ApplicantRole.PRIMARY).findFirst()
                .orElseThrow(() -> new IllegalStateException("Application without primary applicant: " + id));
    }

    public Optional<Applicant> findApplicant(Long applicantId) {
        return applicants.stream().filter(x -> x.getId() != null && x.getId().equals(applicantId)).findFirst();
    }

    public List<Applicant> getApplicants() {
        return Collections.unmodifiableList(applicants);
    }

    public List<StatusHistory> getHistory() {
        return Collections.unmodifiableList(history);
    }

    /** Editable only while DRAFT (QUERY_RAISED edits are handled by the underwriting module later). */
    public void updateLoanDetails(Long productId, String productCode, BigDecimal amount, int tenureMonths,
            String purpose) {
        assertDraft();
        this.productId = productId;
        this.productCode = productCode;
        this.requestedAmount = amount;
        this.tenureMonths = tenureMonths;
        this.purpose = purpose;
    }

    public Applicant addApplicant(Long customerId, ApplicantRole role, String relationship, String name,
            boolean incomeConsidered) {
        assertDraft();
        if (role == ApplicantRole.PRIMARY) {
            throw new BusinessException("LOS-111", "An application has exactly one primary applicant");
        }
        boolean duplicate = applicants.stream().anyMatch(a -> a.getCustomerId().equals(customerId));
        if (duplicate) {
            throw new BusinessException("LOS-112", "This person is already on the application");
        }
        Applicant applicant = new Applicant(this, customerId, role, relationship, name, incomeConsidered);
        applicants.add(applicant);
        return applicant;
    }

    public void removeApplicant(Long applicantId) {
        assertDraft();
        Applicant a = findApplicant(applicantId)
                .orElseThrow(() -> new BusinessException("LOS-113", "Applicant not found on this application"));
        if (a.getRole() == ApplicantRole.PRIMARY) {
            throw new BusinessException("LOS-111", "The primary applicant cannot be removed");
        }
        applicants.remove(a);
    }

    void markSubmitted(Instant now) {
        this.submittedAt = now;
    }

    public void recordCancelReason(String reasonCode) {
        this.cancelReasonCode = reasonCode;
    }

    public void recordRejectionReason(String reasonCode) {
        this.rejectionReasonCode = reasonCode;
    }

    /** Package-private: only ApplicationStateMachine may call this. */
    void applyTransition(ApplicationStatus to, String action, Long userId, String remarks, Instant now) {
        long seconds = Duration.between(stageEnteredAt, now).toSeconds();
        history.add(new StatusHistory(this, status, to, action, userId, remarks, seconds, now));
        if (to == ApplicationStatus.SUBMITTED) {
            markSubmitted(now);
        }
        this.status = to;
        this.stageEnteredAt = now;
    }

    private void assertDraft() {
        if (status != ApplicationStatus.DRAFT) {
            throw new BusinessException("LOS-110", "Only draft applications can be edited (current: " + status + ")");
        }
    }
}
