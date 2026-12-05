package in.secureedge.lending.los.sanction.model;

import in.secureedge.lending.platform.common.model.AuditableEntity;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import lombok.Builder;
import lombok.Getter;

/**
 * Locked sanction terms (los_sanction). Terms are never edited: a re-sanction creates a new row and
 * marks this one SUPERSEDED (Blueprint 4.4).
 */
@Getter
@Entity
@Table(name = "los_sanction")
public class Sanction extends AuditableEntity {

    public enum Status { ACTIVE, SUPERSEDED, EXPIRED, ACCEPTED }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "application_id", nullable = false, updatable = false)
    private Long applicationId;

    @Column(name = "sanction_no", nullable = false, updatable = false)
    private String sanctionNo;

    @Column(nullable = false, updatable = false)
    private BigDecimal amount;

    @Column(nullable = false, updatable = false)
    private BigDecimal roi;

    @Column(name = "tenure_months", nullable = false, updatable = false)
    private int tenureMonths;

    @Column(nullable = false, updatable = false)
    private BigDecimal emi;

    @Column(name = "processing_fee", nullable = false, updatable = false)
    private BigDecimal processingFee;

    @Column(name = "fee_gst", nullable = false, updatable = false)
    private BigDecimal feeGst;

    @Column(name = "max_deviation_level", nullable = false, updatable = false)
    private int maxDeviationLevel;

    @Column(name = "valid_till", nullable = false, updatable = false)
    private LocalDate validTill;

    @jakarta.persistence.Enumerated(jakarta.persistence.EnumType.STRING)
    @Column(nullable = false)
    private Status status;

    @Column(name = "sanctioned_by", nullable = false, updatable = false)
    private Long sanctionedBy;

    @Column(name = "supersedes_id", updatable = false)
    private Long supersedesId;

    @Column(updatable = false)
    private String remarks;

    @OneToMany(mappedBy = "sanction", cascade = CascadeType.ALL)
    @OrderBy("id")
    private List<SanctionCondition> conditions = new ArrayList<>();

    protected Sanction() {
    }

    @Builder
    @SuppressWarnings("checkstyle:ParameterNumber")
    Sanction(Long applicationId, String sanctionNo, BigDecimal amount, BigDecimal roi, int tenureMonths, BigDecimal emi,
            BigDecimal processingFee, BigDecimal feeGst, int maxDeviationLevel, LocalDate validTill, Long sanctionedBy,
            Long supersedesId, String remarks) {
        this.applicationId = applicationId;
        this.sanctionNo = sanctionNo;
        this.amount = amount;
        this.roi = roi;
        this.tenureMonths = tenureMonths;
        this.emi = emi;
        this.processingFee = processingFee;
        this.feeGst = feeGst;
        this.maxDeviationLevel = maxDeviationLevel;
        this.validTill = validTill;
        this.sanctionedBy = sanctionedBy;
        this.supersedesId = supersedesId;
        this.remarks = remarks;
        this.status = Status.ACTIVE;
    }

    public void addCondition(String text, String type) {
        conditions.add(new SanctionCondition(this, text, type));
    }

    public List<SanctionCondition> getConditions() {
        return Collections.unmodifiableList(conditions);
    }

    public void supersede() {
        status = Status.SUPERSEDED;
    }

    public void accept() {
        if (status != Status.ACTIVE) {
            throw new in.secureedge.lending.platform.common.exception.BusinessException("SAN-109",
                    "Only an active sanction can be accepted (current: " + status + ")");
        }
        status = Status.ACCEPTED;
    }

    public void expire() {
        status = Status.EXPIRED;
    }
}
