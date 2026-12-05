package in.secureedge.lending.los.credit.model;

import in.secureedge.lending.platform.common.model.AuditableEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDate;
import lombok.Builder;
import lombok.Getter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** A bureau report on an application (los_bureau_report). A reused report points to the original. */
@Getter
@Entity
@Table(name = "los_bureau_report")
public class BureauReportRecord extends AuditableEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "application_id", nullable = false)
    private Long applicationId;

    @Column(name = "applicant_id", nullable = false)
    private Long applicantId;

    @Column(name = "customer_id", nullable = false)
    private Long customerId;

    @Column(nullable = false)
    private String bureau;

    /** HIT, NO_HIT or ERROR. */
    @Column(nullable = false)
    private String outcome;

    private Integer score;

    @Column(name = "pulled_on", nullable = false)
    private LocalDate pulledOn;

    @Column(name = "valid_till")
    private LocalDate validTill;

    @Column(name = "report_storage_key")
    private String reportStorageKey;

    /** Parsed report: accounts, enquiries, max DPD, flags (BureauSummary as JSON). */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    private String summary;

    @Column(name = "reused_from_id")
    private Long reusedFromId;

    @Column(name = "vendor_ref")
    private String vendorRef;

    @Column(name = "int_log_id")
    private Long intLogId;

    private String message;

    protected BureauReportRecord() {
    }

    @Builder
    @SuppressWarnings("checkstyle:ParameterNumber")
    BureauReportRecord(Long applicationId, Long applicantId, Long customerId, String bureau, String outcome,
            Integer score, LocalDate pulledOn, LocalDate validTill, String reportStorageKey, String summary,
            Long reusedFromId, String vendorRef, Long intLogId, String message) {
        this.applicationId = applicationId;
        this.applicantId = applicantId;
        this.customerId = customerId;
        this.bureau = bureau;
        this.outcome = outcome;
        this.score = score;
        this.pulledOn = pulledOn;
        this.validTill = validTill;
        this.reportStorageKey = reportStorageKey;
        this.summary = summary;
        this.reusedFromId = reusedFromId;
        this.vendorRef = vendorRef;
        this.intLogId = intLogId;
        this.message = message;
    }

    public boolean isUsable() {
        return !"ERROR".equals(outcome);
    }
}
