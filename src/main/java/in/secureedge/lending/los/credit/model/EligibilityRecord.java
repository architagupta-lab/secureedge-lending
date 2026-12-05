package in.secureedge.lending.los.credit.model;

import in.secureedge.lending.platform.common.model.AuditableEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.LocalDate;
import lombok.Builder;
import lombok.Getter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** One eligibility run (los_eligibility). The full input/output is kept in calc_snapshot. */
@Getter
@Entity
@Table(name = "los_eligibility")
public class EligibilityRecord extends AuditableEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "application_id", nullable = false)
    private Long applicationId;

    @Column(name = "net_income", nullable = false)
    private BigDecimal netIncome;

    @Column(name = "existing_emis", nullable = false)
    private BigDecimal existingEmis;

    @Column(nullable = false)
    private BigDecimal rate;

    @Column(nullable = false)
    private BigDecimal foir;

    private BigDecimal ltv;

    private BigDecimal dscr;

    @Column(name = "eligible_amount", nullable = false)
    private BigDecimal eligibleAmount;

    @Column(name = "computed_emi", nullable = false)
    private BigDecimal computedEmi;

    @Column(name = "limited_by", nullable = false)
    private String limitedBy;

    @Column(name = "business_date", nullable = false)
    private LocalDate businessDate;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "calc_snapshot", columnDefinition = "jsonb", nullable = false)
    private String calcSnapshot;

    protected EligibilityRecord() {
    }

    @Builder
    @SuppressWarnings("checkstyle:ParameterNumber")
    EligibilityRecord(Long applicationId, BigDecimal netIncome, BigDecimal existingEmis, BigDecimal rate,
            BigDecimal foir, BigDecimal ltv, BigDecimal eligibleAmount, BigDecimal computedEmi, String limitedBy,
            LocalDate businessDate, String calcSnapshot) {
        this.applicationId = applicationId;
        this.netIncome = netIncome;
        this.existingEmis = existingEmis;
        this.rate = rate;
        this.foir = foir;
        this.ltv = ltv;
        this.eligibleAmount = eligibleAmount;
        this.computedEmi = computedEmi;
        this.limitedBy = limitedBy;
        this.businessDate = businessDate;
        this.calcSnapshot = calcSnapshot;
    }
}
