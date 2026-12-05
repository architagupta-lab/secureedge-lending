package in.secureedge.lending.platform.communication.api;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Customer communication journeys (Blueprint 16.4 - 16.7). */
public interface CommunicationApi {

    enum Trigger { DISBURSAL, DUE_MINUS_N, BOUNCE, DPD, PTP_BROKEN, CLOSURE }

    /**
     * Event trigger (disbursal, bounce, broken promise, closure): queues the journey's steps for the event inside the
     * caller's transaction (idempotent on {@code eventRef}); what is due now is sent after commit.
     */
    void onEvent(Trigger trigger, LoanFacts loan, String eventRef);

    /** EOD: due - N and DPD steps for the loan as of the business date (messages go out the next morning). */
    void evaluateDaily(LoanFacts loan, LocalDate businessDate);

    /** Sends queued messages that are due and inside their window. @return messages sent */
    int dispatchDue();

    /** A tele-caller / field call logged by collections (com_call agent_type HUMAN). */
    void recordHumanCall(HumanCall call);

    /** True while a dispute / complaint / "talk to a human" pause is active on the loan. */
    boolean automatedCollectionPaused(Long loanId);

    /** Messages, calls, conversations, preferences, pauses and payment links (caller checks data scope). */
    Map<String, Object> loanView(Long loanId, Long customerId);

    Map<String, Object> updatePreferences(Long customerId, PreferenceChange change, Long userId);

    Map<String, Object> pause(Long loanId, String reason, String remarks, LocalDate until, Long userId);

    void resume(Long loanId, Long pauseId, String resolution, Long userId);

    Optional<PaymentLinkView> paymentLink(String linkId);

    void paymentLinkPaid(String linkId, String receiptNo);

    /** What the journey needs to know about a loan; {@code params} add event values (e.g. bounced amount). */
    record LoanFacts(Long loanId, String loanNo, Long customerId, Long branchId, String productCode, BigDecimal emi,
            LocalDate firstEmiDate, LocalDate maturityDate, boolean autoDebit, int dpd, BigDecimal overdue,
            Integer nextInstallmentNo, LocalDate nextDueDate, BigDecimal nextDueAmount, int scheduleVersion,
            int bounces180d, int brokenPtps, List<Long> attachmentDocIds, Map<String, String> params) {

        public LoanFacts {
            attachmentDocIds = attachmentDocIds == null ? List.of() : List.copyOf(attachmentDocIds);
            params = params == null ? Map.of() : Map.copyOf(params);
        }

        public LoanFacts with(Map<String, String> extra) {
            Map<String, String> p = new HashMap<>(params);
            p.putAll(extra);
            return new LoanFacts(loanId, loanNo, customerId, branchId, productCode, emi, firstEmiDate, maturityDate, autoDebit,
                    dpd, overdue, nextInstallmentNo, nextDueDate, nextDueAmount, scheduleVersion, bounces180d, brokenPtps,
                    attachmentDocIds, p);
        }

        /** Repayment-behaviour signals for HIGH_RISK steps (bounces in 180 days, broken promises). */
        public LoanFacts withRisk(int bounces, int broken) {
            return new LoanFacts(loanId, loanNo, customerId, branchId, productCode, emi, firstEmiDate, maturityDate, autoDebit,
                    dpd, overdue, nextInstallmentNo, nextDueDate, nextDueAmount, scheduleVersion, bounces, broken,
                    attachmentDocIds, params);
        }

        public LoanFacts withAttachments(List<Long> docIds) {
            return new LoanFacts(loanId, loanNo, customerId, branchId, productCode, emi, firstEmiDate, maturityDate, autoDebit,
                    dpd, overdue, nextInstallmentNo, nextDueDate, nextDueAmount, scheduleVersion, bounces180d, brokenPtps,
                    docIds, params);
        }
    }

    record HumanCall(Long loanId, Long customerId, Long agentId, String outcome, LocalDate ptpDate, BigDecimal ptpAmount,
            String recordingKey) {
    }

    /** Null fields are left unchanged. WhatsApp opt-in needs a source (branch form, app, WhatsApp reply...). */
    record PreferenceChange(String language, Boolean whatsappOptIn, String optInSource, Boolean voiceBotOptOut,
            Boolean emailOptOut, Boolean aiConsent, String pushToken) {
    }

    record PaymentLinkView(String linkId, Long loanId, String loanNo, BigDecimal amount, String status, LocalDate expiresOn) {
    }
}
