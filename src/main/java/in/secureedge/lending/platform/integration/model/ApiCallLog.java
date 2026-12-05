package in.secureedge.lending.platform.integration.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.Builder;
import lombok.Getter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** One external call attempt (int_api_log). Payloads are masked before they get here. */
@Getter
@Entity
@Table(name = "int_api_log")
public class ApiCallLog {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "system", nullable = false)
    private String system;

    @Column(nullable = false)
    private String endpoint;

    @Column(name = "reference_id")
    private String referenceId;

    @Column(nullable = false)
    private int attempt;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    private String request;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    private String response;

    @Column(name = "http_status")
    private Integer httpStatus;

    @Column(nullable = false)
    private String outcome;

    @Column(name = "error_message")
    private String errorMessage;

    @Column(name = "latency_ms", nullable = false)
    private long latencyMs;

    @Column(name = "trace_id")
    private String traceId;

    @Column(nullable = false)
    private Instant at;

    protected ApiCallLog() {
    }

    @Builder
    ApiCallLog(String system, String endpoint, String referenceId, int attempt, String request, String response,
            Integer httpStatus, String outcome, String errorMessage, long latencyMs, String traceId, Instant at) {
        this.system = system;
        this.endpoint = endpoint;
        this.referenceId = referenceId;
        this.attempt = attempt;
        this.request = request;
        this.response = response;
        this.httpStatus = httpStatus;
        this.outcome = outcome;
        this.errorMessage = errorMessage;
        this.latencyMs = latencyMs;
        this.traceId = traceId;
        this.at = at;
    }
}
