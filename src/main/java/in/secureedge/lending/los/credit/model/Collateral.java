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
import lombok.Getter;

/** Security offered for a secured product (los_collateral). LTV = loan / market value. */
@Getter
@Entity
@Table(name = "los_collateral")
public class Collateral extends AuditableEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "application_id", nullable = false)
    private Long applicationId;

    @Column(nullable = false)
    private String type;

    @Column(nullable = false)
    private String description;

    @Column(name = "market_value", nullable = false)
    private BigDecimal marketValue;

    @Column(name = "valuation_date", nullable = false)
    private LocalDate valuationDate;

    @Column(nullable = false)
    private String valuer;

    protected Collateral() {
    }

    public Collateral(Long applicationId, String type, String description, BigDecimal marketValue,
            LocalDate valuationDate, String valuer) {
        this.applicationId = applicationId;
        this.type = type;
        this.description = description;
        this.marketValue = marketValue;
        this.valuationDate = valuationDate;
        this.valuer = valuer;
    }
}
