package in.secureedge.lending.los.underwriting.model;

import in.secureedge.lending.platform.common.model.AuditableEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;

/** One rule result of a policy run (los_policy_result). Rule code + version + actual values = audit evidence. */
@Getter
@Entity
@Table(name = "los_policy_result")
public class PolicyResult extends AuditableEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "application_id", nullable = false)
    private Long applicationId;

    @Column(name = "run_no", nullable = false)
    private int runNo;

    @Column(name = "rule_code", nullable = false)
    private String ruleCode;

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

    @Column(nullable = false)
    private String result;

    @Column(name = "actual_value")
    private String actualValue;

    protected PolicyResult() {
    }

    @SuppressWarnings("checkstyle:ParameterNumber")
    public PolicyResult(Long applicationId, int runNo, String ruleCode, int ruleVersion, String description,
            String expression, String severity, Integer deviationLevel, String result, String actualValue) {
        this.applicationId = applicationId;
        this.runNo = runNo;
        this.ruleCode = ruleCode;
        this.ruleVersion = ruleVersion;
        this.description = description;
        this.expression = expression;
        this.severity = severity;
        this.deviationLevel = deviationLevel;
        this.result = result;
        this.actualValue = actualValue;
    }
}
