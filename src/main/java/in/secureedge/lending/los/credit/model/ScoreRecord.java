package in.secureedge.lending.los.credit.model;

import in.secureedge.lending.platform.common.model.AuditableEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import lombok.Getter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** Scorecard result (los_score_result) with the scorecard version used and a full breakdown. */
@Getter
@Entity
@Table(name = "los_score_result")
public class ScoreRecord extends AuditableEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "application_id", nullable = false)
    private Long applicationId;

    @Column(name = "eligibility_id", nullable = false)
    private Long eligibilityId;

    @Column(name = "scorecard_code", nullable = false)
    private String scorecardCode;

    @Column(name = "scorecard_version", nullable = false)
    private int scorecardVersion;

    @Column(name = "total_score", nullable = false)
    private BigDecimal totalScore;

    @Column(nullable = false)
    private String grade;

    @Column(nullable = false)
    private String decision;

    @Column(name = "roi_premium", nullable = false)
    private BigDecimal roiPremium;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb", nullable = false)
    private String breakdown;

    protected ScoreRecord() {
    }

    public ScoreRecord(Long applicationId, Long eligibilityId, ScorecardEngine.Result r, String breakdownJson) {
        this.applicationId = applicationId;
        this.eligibilityId = eligibilityId;
        this.scorecardCode = r.scorecardCode();
        this.scorecardVersion = r.version();
        this.totalScore = r.total();
        this.grade = r.grade();
        this.decision = r.decision();
        this.roiPremium = r.roiPremium();
        this.breakdown = breakdownJson;
    }
}
