package in.secureedge.lending.los.underwriting.model;

import in.secureedge.lending.platform.common.model.AuditableEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import lombok.Getter;

/** Credit appraisal note (los_appraisal_note). Each save is a new row; the latest counts. */
@Getter
@Entity
@Table(name = "los_appraisal_note")
public class AppraisalNote extends AuditableEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "application_id", nullable = false)
    private Long applicationId;

    @Column(name = "analyst_id", nullable = false)
    private Long analystId;

    @Column(nullable = false)
    private String recommendation;

    @Column(name = "recommended_amount", nullable = false)
    private BigDecimal recommendedAmount;

    @Column(name = "recommended_tenure", nullable = false)
    private int recommendedTenure;

    @Column(nullable = false)
    private String notes;

    protected AppraisalNote() {
    }

    public AppraisalNote(Long applicationId, Long analystId, String recommendation, BigDecimal amount, int tenure,
            String notes) {
        this.applicationId = applicationId;
        this.analystId = analystId;
        this.recommendation = recommendation;
        this.recommendedAmount = amount;
        this.recommendedTenure = tenure;
        this.notes = notes;
    }
}
