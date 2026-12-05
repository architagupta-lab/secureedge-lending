package in.secureedge.lending.los.credit.model;

import in.secureedge.lending.platform.common.model.AuditableEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import lombok.Getter;

/** An existing loan EMI counted in FOIR (los_existing_obligation). Excluding one needs a reason. */
@Getter
@Entity
@Table(name = "los_existing_obligation")
public class ExistingObligation extends AuditableEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "application_id", nullable = false)
    private Long applicationId;

    @Column(name = "applicant_id", nullable = false)
    private Long applicantId;

    @Column(name = "bureau_report_id")
    private Long bureauReportId;

    @Column(nullable = false)
    private String lender;

    @Column(name = "loan_type", nullable = false)
    private String loanType;

    @Column(nullable = false)
    private BigDecimal emi;

    @Column(nullable = false)
    private BigDecimal outstanding;

    @Column(nullable = false)
    private String source;

    @Column(nullable = false)
    private boolean considered;

    @Column(name = "exclusion_reason")
    private String exclusionReason;

    protected ExistingObligation() {
    }

    public ExistingObligation(Long applicationId, Long applicantId, Long bureauReportId, String lender, String loanType,
            BigDecimal emi, BigDecimal outstanding, String source) {
        this.applicationId = applicationId;
        this.applicantId = applicantId;
        this.bureauReportId = bureauReportId;
        this.lender = lender;
        this.loanType = loanType;
        this.emi = emi;
        this.outstanding = outstanding;
        this.source = source;
        this.considered = true;
    }

    /** Counts this EMI in FOIR again. */
    public void include() {
        this.considered = true;
        this.exclusionReason = null;
    }

    /** Leaves this EMI out of FOIR (e.g. loan closing this month, with proof). Reason is audited. */
    public void exclude(String reason) {
        this.considered = false;
        this.exclusionReason = reason;
    }
}
