package in.secureedge.lending.los.application.model;

import in.secureedge.lending.platform.common.model.AuditableEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import lombok.Getter;

/** Declared employment and income of an applicant (los_employment_income). Verified in credit stage. */
@Getter
@Entity
@Table(name = "los_employment_income")
public class EmploymentIncome extends AuditableEntity {

    public enum Type { SALARIED, SELF_EMPLOYED, AGRI }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "applicant_id")
    private Applicant applicant;

    @jakarta.persistence.Enumerated(jakarta.persistence.EnumType.STRING)
    @Column(nullable = false)
    private Type type;

    private String employer;

    @Column(name = "monthly_income", nullable = false)
    private BigDecimal monthlyIncome;

    protected EmploymentIncome() {
    }

    EmploymentIncome(Applicant applicant, Type type, String employer, BigDecimal monthlyIncome) {
        this.applicant = applicant;
        update(type, employer, monthlyIncome);
    }

    void update(Type type, String employer, BigDecimal monthlyIncome) {
        this.type = type;
        this.employer = employer;
        this.monthlyIncome = monthlyIncome;
    }
}
