package in.secureedge.lending.platform.rules.model;

import in.secureedge.lending.platform.common.model.AuditableEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDate;
import lombok.Getter;

/** One version of a policy rule (cfg_policy_rule). Versions are never edited: a change is a new version. */
@Getter
@Entity
@Table(name = "cfg_policy_rule")
public class PolicyRule extends AuditableEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "product_code")
    private String productCode;

    @Column(name = "rule_code", nullable = false)
    private String ruleCode;

    /** Business version of the rule (the inherited {@code version} column is the optimistic lock). */
    @Column(name = "rule_version", nullable = false)
    private int ruleVersion;

    @Column(nullable = false)
    private String description;

    @Column(nullable = false)
    private String expression;

    @Column(nullable = false)
    private String severity;

    @Column(name = "deviation_level")
    private Integer deviationLevel;

    @Column(name = "reject_reason_code")
    private String rejectReasonCode;

    @Column(name = "effective_from", nullable = false)
    private LocalDate effectiveFrom;

    @Column(nullable = false)
    private boolean active;

    protected PolicyRule() {
    }

    @SuppressWarnings("checkstyle:ParameterNumber")
    public PolicyRule(String productCode, String ruleCode, int version, String description, String expression,
            String severity, Integer deviationLevel, String rejectReasonCode, LocalDate effectiveFrom, boolean active) {
        this.productCode = productCode;
        this.ruleCode = ruleCode;
        this.ruleVersion = version;
        this.description = description;
        this.expression = expression;
        this.severity = severity;
        this.deviationLevel = deviationLevel;
        this.rejectReasonCode = rejectReasonCode;
        this.effectiveFrom = effectiveFrom;
        this.active = active;
    }
}
