package in.secureedge.lending.lms.collection.repository;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.stereotype.Repository;

/**
 * SQL moved unchanged out of CollectionService, ReminderJourneyJob: same statements, same parameters, same results.
 */
@Repository
@RequiredArgsConstructor
public class CollectionJdbcRepository {

    private final JdbcTemplate jdbc;

    public List<Long> findLoanIdsNeedingCollection() {
        return jdbc.queryForList("""
                select id from lms_loan_account where (dpd > 0 and status in ('ACTIVE','OVERDUE','NPA','RESTRUCTURED'))
                  or status = 'WRITTEN_OFF'
                union select loan_account_id from lms_collection_case where status = 'OPEN'""", Long.class);
    }

    public int closeCase(LocalDate closedOn, String reason, Object id) {
        return jdbc.update("update lms_collection_case set status = 'CLOSED', closed_on = ?, close_reason = ? where id = ?", closedOn, reason, id);
    }

    public Map<String, Object> getStrategyForDpd(int dpd) {
        return jdbc.queryForMap("""
                select bucket, channel, reminder_template from cfg_collection_strategy
                where ? between from_dpd and to_dpd and active""", dpd);
    }

    public Long insertCaseWithReminder(Long loanId, LocalDate openedOn, Object bucket, String channel, Long agent, LocalDate assignedOn,
            boolean reminderPending) {
        return jdbc.queryForObject("""
                    insert into lms_collection_case (loan_account_id, opened_on, status, bucket, channel, assigned_agent,
                      assigned_on, reminder_pending) values (?, ?, 'OPEN', ?, ?, ?, ?, ?) returning id""", Long.class, loanId, openedOn, bucket, channel,
                              agent, assignedOn, reminderPending);
    }

    public int updateCaseChannel(String channel, Object id) {
        return jdbc.update("update lms_collection_case set channel = ? where id = ?", channel, id);
    }

    public int updateCaseBucket(Object bucket, boolean remind, LocalDate lastReminderOn, Object id) {
        return jdbc.update("""
                    update lms_collection_case set bucket = ?, reminder_pending = reminder_pending or
                      (? and (last_reminder_on is null or last_reminder_on <= ?)) where id = ?""", bucket, remind, lastReminderOn, id);
    }

    public void countOpenCasesPerAgent(RowCallbackHandler handler) {
        jdbc.query("select assigned_agent, count(*) from lms_collection_case where status = 'OPEN' and assigned_agent is not null group by 1", handler);
    }

    public List<Map<String, Object>> findOpenPromises(Long caseId) {
        return jdbc.queryForList("""
                select id, ptp_date, ptp_amount, at as promised_at from lms_collection_activity
                where case_id = ? and type = 'PTP' and ptp_status = 'OPEN'""", caseId);
    }

    public BigDecimal sumReceiptsSince(Long loanId, Object createdAt, LocalDate ptpDate) {
        return jdbc.queryForObject("""
                    select coalesce(sum(amount), 0) from lms_receipt where loan_account_id = ? and status = 'SUCCESS'
                    and created_at >= ? and value_date <= ?""", BigDecimal.class, loanId, createdAt, ptpDate);
    }

    public int updatePromiseStatus(String status, Object id) {
        return jdbc.update("update lms_collection_activity set ptp_status = ? where id = ?", status, id);
    }

    public Long countContactsOnDay(Long caseId, LocalDate date) {
        return jdbc.queryForObject("""
                    select count(*) from lms_collection_activity where case_id = ? and type in ('CALL','VISIT')
                    and (at at time zone 'Asia/Kolkata')::date = ?""", Long.class, caseId, date);
    }

    public Integer getMaxContactsPerDay(Object bucket) {
        return jdbc.queryForObject("select max_contacts_per_day from cfg_collection_strategy where bucket = ?", Integer.class, bucket);
    }

    public int assignCaseToAgent(Long agentId, Long caseId) {
        return jdbc.update("update lms_collection_case set assigned_agent = ?, assigned_on = current_date where id = ?", agentId, caseId);
    }

    public int updateLatestActivityAmount(BigDecimal amount, Long caseId) {
        return jdbc.update("update lms_collection_activity set amount = ? where id = (select max(id) from lms_collection_activity where case_id = ?)", amount,
                caseId);
    }

    public Map<String, Object> getBucketAndChannelForDpd(int value) {
        return jdbc.queryForMap("""
                select bucket, channel from cfg_collection_strategy where ? between from_dpd and to_dpd and active""", value);
    }

    public Long insertCase(Long loanId, LocalDate openedOn, Object bucket, Object channel, Long assignedAgent, LocalDate assignedOn) {
        return jdbc.queryForObject("""
                insert into lms_collection_case (loan_account_id, opened_on, status, bucket, channel, assigned_agent, assigned_on)
                values (?, ?, 'OPEN', ?, ?, ?, ?) returning id""", Long.class, loanId, openedOn, bucket, channel, assignedAgent, assignedOn);
    }

    public List<Map<String, Object>> findActivitiesByCaseId(Long caseId) {
        return jdbc.queryForList("""
                select id, type, outcome, remarks, ptp_date, ptp_amount, ptp_status, agent_id, at from lms_collection_activity
                where case_id = ? order by id desc""", caseId);
    }

    public Long countOpenCasesByAgent(Long id) {
        return jdbc.queryForObject("select count(*) from lms_collection_case where assigned_agent = ? and status = 'OPEN'", Long.class, id);
    }

    public List<Map<String, Object>> findCollectionCaseById(Long caseId) {
        return jdbc.queryForList("select * from lms_collection_case where id = ?", caseId);
    }

    public List<Map<String, Object>> findOpenCaseByLoanAccountId(Long loanId) {
        return jdbc.queryForList("select * from lms_collection_case where loan_account_id = ? and status = 'OPEN'", loanId);
    }

    public int insertCollectionActivity(Long caseId, Long agent, String type, String outcome, String remarks, LocalDate ptpDate, BigDecimal ptpAmount,
            String ptpStatus, Timestamp at) {
        return jdbc.update("""
                insert into lms_collection_activity (case_id, agent_id, type, outcome, remarks, ptp_date, ptp_amount, ptp_status, at)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?)""", caseId, agent, type, outcome, remarks, ptpDate, ptpAmount, ptpStatus, at);
    }

    public Integer countBouncesSince(Long loanId, LocalDate presentationDate) {
        return jdbc.queryForObject("""
                    select count(*) from lms_nach_presentation where loan_account_id = ? and status = 'BOUNCED'
                    and presentation_date > ?""", Integer.class, loanId, presentationDate);
    }

    public Integer countBrokenPromisesSince(Long loanId, LocalDate ptpDate) {
        return jdbc.queryForObject("""
                    select count(*) from lms_collection_activity a join lms_collection_case c on c.id = a.case_id
                    where c.loan_account_id = ? and a.type = 'PTP' and a.ptp_status = 'BROKEN' and a.ptp_date > ?""", Integer.class, loanId, ptpDate);
    }

    private static final String LIST_SQL = """
            select c.id, c.loan_account_id, l.loan_no, l.branch_id, c.status, c.bucket, c.channel, c.assigned_agent,
                   c.opened_on, l.dpd, l.asset_class,
                   (select count(*) from lms_collection_activity a where a.case_id = c.id and a.type = 'PTP' and a.ptp_status = 'BROKEN') as broken_ptps
            from lms_collection_case c join lms_loan_account l on l.id = c.loan_account_id""";

    public List<Map<String, Object>> findOpenCasesByAgent(Long agentId) {
        return jdbc.queryForList(LIST_SQL + " where c.status = 'OPEN' and c.assigned_agent = ? order by l.dpd desc", agentId);
    }

    public List<Map<String, Object>> findCases(String status, String bucket, Long agentId) {
        return jdbc.queryForList(LIST_SQL + " where c.status = coalesce(?, c.status) and c.bucket = coalesce(?, c.bucket)"
                + " and (?::bigint is null or c.assigned_agent = ?) order by l.dpd desc limit 500",
                status, bucket, agentId, agentId);
    }
}
