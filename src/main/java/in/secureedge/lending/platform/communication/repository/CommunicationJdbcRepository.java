package in.secureedge.lending.platform.communication.repository;

import in.secureedge.lending.platform.communication.api.CommunicationApi;
import in.secureedge.lending.platform.communication.api.CommunicationApi.PaymentLinkView;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * SQL moved unchanged out of CommunicationHousekeepingJob, CommunicationService: same statements, same parameters, same results.
 */
@Repository
@RequiredArgsConstructor
public class CommunicationJdbcRepository {

    private final JdbcTemplate jdbc;

    public List<Long> findCallsWithExpiredRecordings(LocalDate retainUntil) {
        return jdbc.queryForList("select id from com_call where recording_key is not null and retain_until <= ?", Long.class, retainUntil);
    }

    public int resolveExpiredPauses(LocalDate pausedUntil) {
        return jdbc.update("""
                    update com_pause set status = 'RESOLVED', resolved_at = now(), resolution = 'Pause period ended'
                    where status = 'ACTIVE' and paused_until < ?""", pausedUntil);
    }

    public int expireUnsentMessages(LocalDate expiresOn) {
        return jdbc.update("update com_message set status = 'EXPIRED', status_reason = 'NOT_SENT_IN_TIME' where status = 'QUEUED' and expires_on < ?",
                expiresOn);
    }

    public int expirePaymentLinks(LocalDate expiresOn) {
        return jdbc.update("update com_payment_link set status = 'EXPIRED' where status = 'ACTIVE' and expires_on <= ?", expiresOn);
    }

    public String getRecordingKey(Long id) {
        return jdbc.queryForObject("select recording_key from com_call where id = ?", String.class, id);
    }

    public int clearRecordingKey(Long id) {
        return jdbc.update("update com_call set recording_key = null where id = ?", id);
    }

    public int insertCall(Long loanId, Long customerId, Long agentId, Timestamp startAt, Timestamp endAt, String outcome, LocalDate ptpDate,
            BigDecimal ptpAmount, String recordingKey, LocalDate retainUntil) {
        return jdbc.update("""
                insert into com_call (loan_account_id, customer_id, agent_type, agent_id, status, start_at, end_at, outcome, ptp_date,
                  ptp_amount, recording_key, retain_until) values (?, ?, 'HUMAN', ?, 'COMPLETED', ?, ?, ?, ?, ?, ?, ?)""", loanId, customerId, agentId,
                          startAt, endAt, outcome, ptpDate, ptpAmount, recordingKey, retainUntil);
    }

    public List<Map<String, Object>> findPausesByLoanAccountId(Long loanId) {
        return jdbc.queryForList("""
                select id, reason, remarks, status, paused_at, paused_until, raised_by, resolved_by, resolved_at, resolution
                from com_pause where loan_account_id = ? order by id desc""", loanId);
    }

    public List<Map<String, Object>> findMessagesByLoanAccountId(Long loanId) {
        return jdbc.queryForList("""
                select id, channel, template_code, category, status, status_reason, send_on, sent_at, delivered_at, read_at,
                  dest_masked, content_masked, reply, language, ai_inference_id
                from com_message where loan_account_id = ? order by id desc limit 200""", loanId);
    }

    public List<Map<String, Object>> findCallsByLoanAccountId(Long loanId) {
        return jdbc.queryForList("""
                select id, agent_type, agent_id, script_code, script_version, status, start_at, end_at, outcome, ptp_date, ptp_amount,
                  recording_key is not null as recorded, sentiment, compliance_flags, retain_until
                from com_call where loan_account_id = ? order by id desc limit 100""", loanId);
    }

    public List<Map<String, Object>> findConversationsByLoanAccountId(Long loanId) {
        return jdbc.queryForList("""
                select id, channel, direction, text_masked, intent, handled_by, at from com_conversation
                where loan_account_id = ? order by id desc limit 100""", loanId);
    }

    public List<Map<String, Object>> findPaymentLinksByLoanAccountId(Long loanId) {
        return jdbc.queryForList("""
                select link_id, amount, status, expires_on, receipt_no, created_at, paid_at from com_payment_link
                where loan_account_id = ? order by created_at desc limit 50""", loanId);
    }

    public Optional<CommunicationApi.PaymentLinkView> findPaymentLinkByLinkId(String linkId) {
        return jdbc.query("""
                select link_id, loan_account_id, loan_no, amount, status, expires_on from com_payment_link where link_id = ?""",
                        rs -> rs.next() ? Optional.of(new PaymentLinkView(rs.getString(1), rs.getLong(2), rs.getString(3),
                        rs.getBigDecimal(4), rs.getString(5), rs.getDate(6).toLocalDate())) : Optional.empty(), linkId);
    }

    public int markPaymentLinkPaid(String receiptNo, Timestamp paidAt, String linkId) {
        return jdbc.update("update com_payment_link set status = 'PAID', receipt_no = ?, paid_at = ? where link_id = ? and status <> 'PAID'", receiptNo,
                paidAt, linkId);
    }
}
