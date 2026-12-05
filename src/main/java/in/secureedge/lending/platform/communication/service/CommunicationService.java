package in.secureedge.lending.platform.communication.service;

import in.secureedge.lending.platform.batch.api.BusinessDateService;
import in.secureedge.lending.platform.communication.api.CommunicationApi;
import in.secureedge.lending.platform.communication.channel.CommunicationRules;
import in.secureedge.lending.platform.communication.channel.MessageDispatcher;
import in.secureedge.lending.platform.communication.conversation.CustomerActions;
import in.secureedge.lending.platform.communication.journey.JourneyEngine;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Facade of the communication layer for LMS modules and the loan-level screens. */
@Service
class CommunicationService implements CommunicationApi {

    private final JourneyEngine engine;
    private final MessageDispatcher dispatcher;
    private final CustomerActions actions;
    private final CommunicationRules rules;
    private final BusinessDateService businessDate;
    private final JdbcTemplate jdbc;

    @Value("${secureedge.communication.recording-retention-days:180}")
    private int retentionDays;

    CommunicationService(JourneyEngine engine, MessageDispatcher dispatcher, CustomerActions actions, CommunicationRules rules,
            BusinessDateService businessDate, JdbcTemplate jdbc) {
        this.engine = engine;
        this.dispatcher = dispatcher;
        this.actions = actions;
        this.rules = rules;
        this.businessDate = businessDate;
        this.jdbc = jdbc;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void onEvent(Trigger trigger, LoanFacts loan, String eventRef) {
        engine.onEvent(trigger, loan, eventRef);
    }

    @Override
    @Transactional
    public void evaluateDaily(LoanFacts loan, LocalDate date) {
        engine.evaluateDaily(loan, date);
    }

    @Override
    public int dispatchDue() {
        return dispatcher.dispatchDue();
    }

    @Override
    @Transactional
    public void recordHumanCall(HumanCall c) {
        Timestamp now = Timestamp.from(rules.now());
        jdbc.update("""
                insert into com_call (loan_account_id, customer_id, agent_type, agent_id, status, start_at, end_at, outcome, ptp_date,
                  ptp_amount, recording_key, retain_until) values (?, ?, 'HUMAN', ?, 'COMPLETED', ?, ?, ?, ?, ?, ?, ?)""",
                c.loanId(), c.customerId(), c.agentId(), now, now, c.outcome(), c.ptpDate(), c.ptpAmount(), c.recordingKey(),
                businessDate.today().plusDays(retentionDays));
    }

    @Override
    @Transactional(readOnly = true)
    public boolean automatedCollectionPaused(Long loanId) {
        return rules.activePause(loanId).isPresent();
    }

    @Override
    @Transactional(readOnly = true)
    public Map<String, Object> loanView(Long loanId, Long customerId) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("preferences", CustomerActions.view(rules.preference(customerId)));
        out.put("activePause", rules.activePause(loanId).orElse(null));
        out.put("pauses", jdbc.queryForList("""
                select id, reason, remarks, status, paused_at, paused_until, raised_by, resolved_by, resolved_at, resolution
                from com_pause where loan_account_id = ? order by id desc""", loanId));
        out.put("messages", jdbc.queryForList("""
                select id, channel, template_code, category, status, status_reason, send_on, sent_at, delivered_at, read_at,
                  dest_masked, content_masked, reply, language, ai_inference_id
                from com_message where loan_account_id = ? order by id desc limit 200""", loanId));
        out.put("calls", jdbc.queryForList("""
                select id, agent_type, agent_id, script_code, script_version, status, start_at, end_at, outcome, ptp_date, ptp_amount,
                  recording_key is not null as recorded, sentiment, compliance_flags, retain_until
                from com_call where loan_account_id = ? order by id desc limit 100""", loanId));
        out.put("conversations", jdbc.queryForList("""
                select id, channel, direction, text_masked, intent, handled_by, at from com_conversation
                where loan_account_id = ? order by id desc limit 100""", loanId));
        out.put("paymentLinks", jdbc.queryForList("""
                select link_id, amount, status, expires_on, receipt_no, created_at, paid_at from com_payment_link
                where loan_account_id = ? order by created_at desc limit 50""", loanId));
        return out;
    }

    @Override
    @Transactional
    public Map<String, Object> updatePreferences(Long customerId, PreferenceChange change, Long userId) {
        return actions.updatePreferences(customerId, change, userId);
    }

    @Override
    @Transactional
    public Map<String, Object> pause(Long loanId, String reason, String remarks, LocalDate until, Long userId) {
        return actions.pause(loanId, reason, remarks, until, userId);
    }

    @Override
    @Transactional
    public void resume(Long loanId, Long pauseId, String resolution, Long userId) {
        actions.resume(loanId, pauseId, resolution, userId);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<PaymentLinkView> paymentLink(String linkId) {
        return jdbc.query("""
                select link_id, loan_account_id, loan_no, amount, status, expires_on from com_payment_link where link_id = ?""",
                rs -> rs.next() ? Optional.of(new PaymentLinkView(rs.getString(1), rs.getLong(2), rs.getString(3),
                        rs.getBigDecimal(4), rs.getString(5), rs.getDate(6).toLocalDate())) : Optional.empty(), linkId);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void paymentLinkPaid(String linkId, String receiptNo) {
        jdbc.update("update com_payment_link set status = 'PAID', receipt_no = ?, paid_at = ? where link_id = ? and status <> 'PAID'",
                receiptNo, Timestamp.from(rules.now()), linkId);
    }
}
