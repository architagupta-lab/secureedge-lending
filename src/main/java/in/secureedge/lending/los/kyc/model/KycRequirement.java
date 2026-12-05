package in.secureedge.lending.los.kyc.model;

import in.secureedge.lending.los.kyc.enums.CheckType;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;

/**
 * Which checks are mandatory for which applicant role (cfg_kyc_requirement). product_code null = all
 * products; a product-specific row set replaces the default set for that product. Configuration, not code.
 */
@Getter
@Entity
@Table(name = "cfg_kyc_requirement")
public class KycRequirement {

    @Id
    private Long id;

    @Column(name = "product_code")
    private String productCode;

    @Column(name = "applicant_role", nullable = false)
    private String applicantRole;

    @Enumerated(EnumType.STRING)
    @Column(name = "check_type", nullable = false)
    private CheckType checkType;

    @Column(nullable = false)
    private boolean active;

    protected KycRequirement() {
    }
}
