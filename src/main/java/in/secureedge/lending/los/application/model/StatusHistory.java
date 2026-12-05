package in.secureedge.lending.los.application.model;

import in.secureedge.lending.los.application.enums.ApplicationStatus;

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
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.Getter;

/** One status change (los_status_history). Immutable once written. */
@Getter
@Entity
@Table(name = "los_status_history")
public class StatusHistory {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "application_id")
    private LoanApplication application;

    @Enumerated(EnumType.STRING)
    @Column(name = "from_status")
    private ApplicationStatus fromStatus;

    @Enumerated(EnumType.STRING)
    @Column(name = "to_status", nullable = false)
    private ApplicationStatus toStatus;

    @Column(nullable = false)
    private String action;

    @Column(name = "user_id")
    private Long userId;

    private String remarks;

    /** Seconds spent in {@code fromStatus} (stage TAT, Blueprint 4.4). */
    @Column(name = "stage_duration_seconds")
    private Long stageDurationSeconds;

    @Column(nullable = false)
    private Instant at;

    protected StatusHistory() {
    }

    StatusHistory(LoanApplication application, ApplicationStatus from, ApplicationStatus to, String action,
            Long userId, String remarks, Long stageDurationSeconds, Instant at) {
        this.application = application;
        this.fromStatus = from;
        this.toStatus = to;
        this.action = action;
        this.userId = userId;
        this.remarks = remarks;
        this.stageDurationSeconds = stageDurationSeconds;
        this.at = at;
    }
}
