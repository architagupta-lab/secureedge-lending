package in.secureedge.lending.platform.batch.repository;

import java.util.Map;
import java.util.List;
import java.sql.Timestamp;
import java.time.LocalDate;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * SQL moved unchanged out of EodRunner: same statements, same parameters, same results.
 */
@Repository
@RequiredArgsConstructor
public class EodJdbcRepository {

    private final JdbcTemplate jdbc;

    public String findJobErrors(String job, LocalDate businessDate) {
        return jdbc.query("""
                    select e.message from bat_job_error e join bat_job_run j on j.id = e.job_run_id
                    where j.job_name = ? and j.business_date = ? order by e.id limit 1""", rs -> rs.next() ? rs.getString(1) : "", job, businessDate);
    }

    public int markBusinessDateOpen() {
        return jdbc.update("update bat_business_date set status = 'OPEN' where status = 'EOD'");
    }

    public Boolean tryAdvisoryLock(long value) {
        return jdbc.queryForObject("select pg_try_advisory_xact_lock(?)", Boolean.class, value);
    }

    public String findJobRunStatus(String name, LocalDate day) {
        return jdbc.query("select status from bat_job_run where job_name = ? and business_date = ?", rs -> rs.next() ? rs.getString(1) : null, name, day);
    }

    public int markBusinessDateClosed(LocalDate day) {
        return jdbc.update("update bat_business_date set status = 'CLOSED', closed_at = now() where business_date = ?", day);
    }

    public int insertBusinessDate(LocalDate businessDate) {
        return jdbc.update("insert into bat_business_date (business_date, status) values (?, 'OPEN')", businessDate);
    }

    public int markBusinessDateEod(LocalDate day) {
        return jdbc.update("update bat_business_date set status = 'EOD' where business_date = ? and status = 'OPEN'", day);
    }

    public int deleteUnfinishedJobRun(String name, LocalDate day) {
        return jdbc.update("delete from bat_job_run where job_name = ? and business_date = ? and status <> 'COMPLETED'", name, day);
    }

    public Long insertJobRun(String name, LocalDate day, Timestamp startedAt) {
        return jdbc.queryForObject("""
                    insert into bat_job_run (job_name, business_date, status, started_at) values (?, ?, 'RUNNING', ?)
                    returning id""", Long.class, name, day, startedAt);
    }

    public int insertJobError(Long runId, Long item, String message) {
        return jdbc.update("insert into bat_job_error (job_run_id, item_id, message) values (?, ?, ?)", runId, item, message);
    }

    public int finishJobRun(String status, int okF, int failedF, Long runId) {
        return jdbc.update("""
                update bat_job_run set status = ?, processed = ?, failed = ?, ended_at = now() where id = ?""", status, okF, failedF, runId);
    }

    /** Completed runs of a job for business dates in [from, to): none means the job missed that month-end. */
    public long countCompletedRuns(String jobName, LocalDate fromInclusive, LocalDate toExclusive) {
        Long n = jdbc.queryForObject("""
                select count(*) from bat_job_run where job_name = ? and business_date >= ? and business_date < ?
                and status like 'COMPLETED%'""", Long.class, jobName, java.sql.Date.valueOf(fromInclusive),
                java.sql.Date.valueOf(toExclusive));
        return n == null ? 0 : n;
    }

    public Boolean isHoliday(LocalDate holidayDate) {
        return jdbc.queryForObject("select exists (select 1 from mst_holiday where holiday_date = ? and active)", Boolean.class, holidayDate);
    }

    public List<Map<String, Object>> findRecentJobRuns() {
        return jdbc.queryForList("""
                select job_name, business_date, status, processed, failed, started_at, ended_at
                from bat_job_run order by id desc limit 50""");
    }
}
