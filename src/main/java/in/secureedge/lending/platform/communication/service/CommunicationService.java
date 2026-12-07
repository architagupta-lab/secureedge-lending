package in.secureedge.lending.platform.communication.service;

import in.secureedge.lending.platform.communication.repository.CommunicationJdbcRepository;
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
    private final CommunicationJdbcRepository communicationJdbcRepository;

    @Value("${secureedge.communication.recording-retention-days:180}")
    private int retentionDays;

    CommunicationService(JourneyEngine engine, MessageDispatcher dispatcher, CustomerActions actions, CommunicationRules rules,
            BusinessDateService businessDate, CommunicationJdbcRepository communicationJdbcRepository) {
        this.engine = engine;
        this.dispatcher = dispatcher;
        this.actions = actions;
        this.rules = rules;
        this.businessDate = businessDate;
        this.communicationJdbcRepository = communicationJdbcRepository;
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
        communicationJdbcRepository.insertCall(c.loanId(), c.customerId(), c.agentId(), now, now, c.outcome(), c.ptpDate(), c.ptpAmount(), c.recordingKey(),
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
        out.put("pauses", communicationJdbcRepository.findPausesByLoanAccountId(loanId));
        out.put("messages", communicationJdbcRepository.findMessagesByLoanAccountId(loanId));
        out.put("calls", communicationJdbcRepository.findCallsByLoanAccountId(loanId));
        out.put("conversations", communicationJdbcRepository.findConversationsByLoanAccountId(loanId));
        out.put("paymentLinks", communicationJdbcRepository.findPaymentLinksByLoanAccountId(loanId));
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
        return communicationJdbcRepository.findPaymentLinkByLinkId(linkId);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void paymentLinkPaid(String linkId, String receiptNo) {
        communicationJdbcRepository.markPaymentLinkPaid(receiptNo, Timestamp.from(rules.now()), linkId);
    }
}
