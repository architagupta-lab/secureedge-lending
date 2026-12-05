package in.secureedge.lending.platform.batch.service;

import in.secureedge.lending.platform.batch.api.BusinessDateService;
import in.secureedge.lending.platform.batch.api.EodApi;
import in.secureedge.lending.platform.batch.api.EodJob;
import in.secureedge.lending.platform.common.exception.BusinessException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * EOD orchestrator (Blueprint 13): runs jobs in order for the business date, one transaction per item
 * (a failing loan is logged in bat_job_error and does not stop the others), records bat_job_run, skips
 * jobs already COMPLETED for the date (restart), and rolls the business date (skipping mst_holiday) only
 * when every job completed without errors. Single node: PostgreSQL advisory lock (ShedLock equivalent).
 *
 * <p>Deviation from Blueprint 6.2 (Spring Batch + ShedLock), recorded in REQUIREMENTS_TRACEABILITY: same
 * guarantees with far less machinery; jobs keep the per-item contract, so moving to Spring Batch later
 * means wrapping {@link EodJob} in a chunk step.
 */
@Service
public class EodRunner implements EodApi {

    private static final Logger log = LoggerFactory.getLogger(EodRunner.class);
    private static final long LOCK_KEY = 7_340_001L;

    private final List<EodJob> jobs;
    private final org.springframework.context.ApplicationEventPublisher events;
    private final in.secureedge.lending.platform.audit.api.AuditApi audit;
    private final BusinessDateService businessDate;
    private final JdbcTemplate jdbc;
    /** Outer transaction: holds the advisory lock and rolls the business date. */
    private final TransactionTemplate tx;
    /** Per-item / bookkeeping work: separate transactions so one failure never rolls back the others. */
    private final TransactionTemplate itemTx;

    EodRunner(List<EodJob> jobs, org.springframework.context.ApplicationEventPublisher events,
            in.secureedge.lending.platform.audit.api.AuditApi audit, BusinessDateService businessDate, JdbcTemplate jdbc,
            org.springframework.transaction.PlatformTransactionManager txManager) {
        this.jobs = jobs.stream().sorted(Comparator.comparingInt(EodJob::order)).toList();
        this.events = events;
        this.audit = audit;
        this.businessDate = businessDate;
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(txManager);
        this.itemTx = new TransactionTemplate(txManager);
        this.itemTx.setPropagationBehavior(TransactionTemplate.PROPAGATION_REQUIRES_NEW);
    }

    @Override
    public Result run(String triggeredBy) {
        Result r;
        try {
            r = runLocked(triggeredBy);
        } catch (BusinessException e) {
            throw e; // already running elsewhere - not a failure of this day
        } catch (RuntimeException e) {
            alert("EOD crashed: " + e.getClass().getSimpleName() + " " + e.getMessage());
            throw e;
        }
        if ("FAILED".equals(r.status())) {
            JobResult bad = r.jobs().stream().filter(j -> !j.status().startsWith("COMPLETED") && !j.status().startsWith("SKIPPED"))
                    .findFirst().orElse(r.jobs().get(r.jobs().size() - 1));
            String firstError = jdbc.query("""
                    select e.message from bat_job_error e join bat_job_run j on j.id = e.job_run_id
                    where j.job_name = ? and j.business_date = ? order by e.id limit 1""",
                    rs -> rs.next() ? rs.getString(1) : "", bad.job(), r.businessDate());
            alert("EOD " + r.businessDate() + " stopped at " + bad.job() + " (" + bad.failed() + " failed). "
                    + (firstError.length() > 120 ? firstError.substring(0, 120) : firstError));
        }
        return r;
    }

    private void alert(String text) {
        try {
            events.publishEvent(new in.secureedge.lending.platform.batch.api.EodFailedEvent(businessDate.today(), text));
        } catch (RuntimeException e) {
            log.error("Could not send the EOD failure alert: {}", text, e); // the failure itself is already logged
        }
    }

    @Override
    public void reopenDay(String reason, String username) {
        if (reason == null || reason.trim().length() < 10) {
            throw new BusinessException("BAT-103", "Give a reason of at least 10 characters");
        }
        int n = itemTx.execute(s -> jdbc.update("update bat_business_date set status = 'OPEN' where status = 'EOD'"));
        if (n == 0) {
            throw new BusinessException("BAT-104", "The business day is not locked");
        }
        itemTx.executeWithoutResult(s -> audit.record("EOD", null, "DAY_REOPENED", java.util.Map.of("status", "EOD"),
                java.util.Map.of("status", "OPEN", "reason", reason.trim(), "by", username)));
        log.warn("Business day {} reopened by {}: {}", businessDate.today(), username, reason);
    }

    private Result runLocked(String triggeredBy) {
        return tx.execute(lockTx -> {
            Boolean locked = jdbc.queryForObject("select pg_try_advisory_xact_lock(?)", Boolean.class, LOCK_KEY);
            if (!Boolean.TRUE.equals(locked)) {
                throw new BusinessException("BAT-101", "EOD is already running on another node", HttpStatus.CONFLICT);
            }
            LocalDate day = businessDate.today();
            log.info("EOD started for {} by {}", day, triggeredBy);
            List<JobResult> results = new ArrayList<>();
            boolean allOk = true;
            for (EodJob job : jobs) {
                String done = jdbc.query("select status from bat_job_run where job_name = ? and business_date = ?",
                        rs -> rs.next() ? rs.getString(1) : null, job.name(), day);
                if ("COMPLETED".equals(done)) {
                    results.add(new JobResult(job.name(), "SKIPPED_ALREADY_DONE", 0, 0, 0));
                    lockIfPreCheck(job, day);
                    continue;
                }
                JobResult r = runJob(job, day);
                results.add(r);
                if ("COMPLETED".equals(r.status())) {
                    lockIfPreCheck(job, day);
                }
                if (!"COMPLETED".equals(r.status())) {
                    allOk = false;
                    break; // later jobs depend on earlier ones (Blueprint 13.1 "depends on")
                }
            }
            if (!allOk) {
                log.error("EOD for {} stopped: {}", day, results);
                return new Result(day, null, "FAILED", results);
            }
            LocalDate next = nextWorkingDay(day);
            // one transaction: other sessions see either the old day or the new one, never no current day
            itemTx.executeWithoutResult(st -> {
                jdbc.update("update bat_business_date set status = 'CLOSED', closed_at = now() where business_date = ?", day);
                jdbc.update("insert into bat_business_date (business_date, status) values (?, 'OPEN')", next);
            });
            log.info("EOD completed for {}; business date is now {}", day, next);
            return new Result(day, next, "COMPLETED", results);
        });
    }

    /** Committed in its own transaction so other sessions see the lock at once. */
    private void lockIfPreCheck(EodJob job, LocalDate day) {
        if (job.locksDay()) {
            itemTx.executeWithoutResult(s -> jdbc.update(
                    "update bat_business_date set status = 'EOD' where business_date = ? and status = 'OPEN'", day));
        }
    }

    private JobResult runJob(EodJob job, LocalDate day) {
        long start = System.currentTimeMillis();
        Long runId = itemTx.execute(s -> {
            jdbc.update("delete from bat_job_run where job_name = ? and business_date = ? and status <> 'COMPLETED'",
                    job.name(), day);
            return jdbc.queryForObject("""
                    insert into bat_job_run (job_name, business_date, status, started_at) values (?, ?, 'RUNNING', ?)
                    returning id""", Long.class, job.name(), day, java.sql.Timestamp.from(Instant.now()));
        });
        int ok = 0;
        int failed = 0;
        for (Long item : job.items(day)) {
            try {
                itemTx.executeWithoutResult(s -> job.process(item, day));
                ok++;
            } catch (RuntimeException e) {
                failed++;
                log.error("EOD {} failed for item {}: {}", job.name(), item, e.toString());
                itemTx.executeWithoutResult(s -> jdbc.update(
                        "insert into bat_job_error (job_run_id, item_id, message) values (?, ?, ?)", runId, item,
                        truncate(e.getClass().getSimpleName() + ": " + e.getMessage())));
            }
        }
        String status = failed == 0 ? "COMPLETED" : "COMPLETED_WITH_ERRORS";
        final int okF = ok;
        final int failedF = failed;
        itemTx.executeWithoutResult(s -> jdbc.update("""
                update bat_job_run set status = ?, processed = ?, failed = ?, ended_at = now() where id = ?""",
                status, okF, failedF, runId));
        return new JobResult(job.name(), status, ok, failed, System.currentTimeMillis() - start);
    }

    private LocalDate nextWorkingDay(LocalDate day) {
        LocalDate next = day.plusDays(1);
        while (Boolean.TRUE.equals(jdbc.queryForObject(
                "select exists (select 1 from mst_holiday where holiday_date = ? and active)", Boolean.class, next))) {
            next = next.plusDays(1);
        }
        return next;
    }

    private static String truncate(String s) {
        return s.length() <= 500 ? s : s.substring(0, 500);
    }
}
