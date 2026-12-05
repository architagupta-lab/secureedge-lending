package in.secureedge.lending.platform.workflow.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import lombok.Getter;

/** Row of cfg_delegation_matrix. rank orders authorities from lowest (1) upwards. */
@Getter
@Entity
@Table(name = "cfg_delegation_matrix")
public class DelegationRule {

    @Id
    private Long id;

    @Column(name = "product_code")
    private String productCode;

    @Column(name = "role_code", nullable = false)
    private String roleCode;

    @Column(name = "branch_type", nullable = false)
    private String branchType;

    @Column(name = "max_amount", nullable = false)
    private BigDecimal maxAmount;

    @Column(name = "max_deviation_level", nullable = false)
    private int maxDeviationLevel;

    @Column(nullable = false)
    private int rank;

    @Column(nullable = false)
    private boolean active;

    protected DelegationRule() {
    }
}
