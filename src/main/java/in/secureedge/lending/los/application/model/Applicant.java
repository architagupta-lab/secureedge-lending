package in.secureedge.lending.los.application.model;

import in.secureedge.lending.los.application.enums.ApplicantRole;

import in.secureedge.lending.platform.common.model.AuditableEntity;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import lombok.Getter;

/**
 * A person on the application (los_applicant). Links to the customer master by id only
 * (no cross-module JPA relation, Blueprint 6.4).
 */
@Getter
@Entity
@Table(name = "los_applicant")
public class Applicant extends AuditableEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "application_id")
    private LoanApplication application;

    @Column(name = "customer_id", nullable = false)
    private Long customerId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private ApplicantRole role;

    /** Relationship to the primary applicant (SPOUSE, FATHER ...); null for PRIMARY. */
    private String relationship;

    /** Name snapshot for lists and documents; the customer master stays the source of truth. */
    @Column(name = "display_name", nullable = false)
    private String displayName;

    @Column(name = "income_considered", nullable = false)
    private boolean incomeConsidered;

    @OneToOne(mappedBy = "applicant", cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.LAZY)
    private EmploymentIncome employment;

    protected Applicant() {
    }

    Applicant(LoanApplication application, Long customerId, ApplicantRole role, String relationship,
            String displayName, boolean incomeConsidered) {
        this.application = application;
        this.customerId = customerId;
        this.role = role;
        this.relationship = relationship;
        this.displayName = displayName;
        this.incomeConsidered = incomeConsidered;
    }

    public void setEmployment(EmploymentIncome.Type type, String employer, BigDecimal monthlyIncome) {
        if (type == null || monthlyIncome == null) {
            this.employment = null;
            return;
        }
        if (employment == null) {
            employment = new EmploymentIncome(this, type, employer, monthlyIncome);
        } else {
            employment.update(type, employer, monthlyIncome);
        }
    }
}
