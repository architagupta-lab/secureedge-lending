package in.secureedge.lending.platform.product.model;

import in.secureedge.lending.platform.common.model.AuditableEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.LocalDate;
import lombok.Getter;

/** One version of a loan product (cfg_loan_product). Versions are separated by effective dates. */
@Getter
@Entity
@Table(name = "cfg_loan_product")
public class LoanProduct extends AuditableEntity {

    public enum Category { PERSONAL, HOME, GOLD, KCC, MSME, VEHICLE }
    public enum InterestType { FIXED, FLOATING }
    public enum InterestMethod { REDUCING, FLAT }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String code;

    @Column(nullable = false)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Category category;

    @Column(nullable = false)
    private boolean secured;

    @Column(name = "min_amount", nullable = false)
    private BigDecimal minAmount;

    @Column(name = "max_amount", nullable = false)
    private BigDecimal maxAmount;

    @Column(name = "min_tenure_months", nullable = false)
    private int minTenureMonths;

    @Column(name = "max_tenure_months", nullable = false)
    private int maxTenureMonths;

    @Enumerated(EnumType.STRING)
    @Column(name = "interest_type", nullable = false)
    private InterestType interestType;

    @Enumerated(EnumType.STRING)
    @Column(name = "interest_method", nullable = false)
    private InterestMethod interestMethod;

    private String benchmark;

    private BigDecimal spread;

    @Column(name = "max_foir", nullable = false)
    private BigDecimal maxFoir;

    @Column(name = "max_ltv")
    private BigDecimal maxLtv;

    @Column(name = "card_rate", nullable = false)
    private BigDecimal cardRate;

    @Column(name = "emi_rounding", nullable = false)
    private String emiRounding;

    @Column(name = "effective_from", nullable = false)
    private LocalDate effectiveFrom;

    @Column(name = "effective_to")
    private LocalDate effectiveTo;

    @Column(nullable = false)
    private boolean active;

    protected LoanProduct() {
    }

    public LoanProduct(String code, LocalDate effectiveFrom) {
        this.code = code;
        this.effectiveFrom = effectiveFrom;
        this.active = true;
    }

    /** Applies admin-editable fields. Validation happens in ProductAdminService before calling. */
    public void apply(String name, Category category, boolean secured, BigDecimal minAmount, BigDecimal maxAmount,
            int minTenure, int maxTenure, InterestType interestType, InterestMethod interestMethod,
            String benchmark, BigDecimal spread, BigDecimal cardRate, String emiRounding, LocalDate effectiveTo,
            boolean active, BigDecimal maxFoir, BigDecimal maxLtv) {
        this.maxFoir = maxFoir;
        this.maxLtv = maxLtv;
        this.name = name;
        this.category = category;
        this.secured = secured;
        this.minAmount = minAmount;
        this.maxAmount = maxAmount;
        this.minTenureMonths = minTenure;
        this.maxTenureMonths = maxTenure;
        this.interestType = interestType;
        this.interestMethod = interestMethod;
        this.benchmark = benchmark;
        this.spread = spread;
        this.cardRate = cardRate;
        this.emiRounding = emiRounding;
        this.effectiveTo = effectiveTo;
        this.active = active;
    }
}
