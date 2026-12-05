package in.secureedge.lending.lms.closure.service;

import in.secureedge.lending.lms.loanaccount.api.LoanAccountApi;
import in.secureedge.lending.los.kyc.api.KycApi;
import in.secureedge.lending.platform.audit.api.AuditApi;
import in.secureedge.lending.platform.batch.api.BusinessDateService;
import in.secureedge.lending.platform.integration.api.CbsPort;
import in.secureedge.lending.platform.integration.api.OutboxHandler;
import in.secureedge.lending.platform.workflow.api.TaskApi;
import java.math.BigDecimal;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** CBS_REFUND: pays the excess to the borrower's verified account. At-least-once, idempotent (ref RFD-{id}). */
@Component
@RequiredArgsConstructor
class RefundHandler implements OutboxHandler {

    static final String EVENT = "CBS_REFUND";

    private final JdbcTemplate jdbc;
    private final LoanAccountApi loans;
    private final KycApi kyc;
    private final CbsPort cbs;
    private final TaskApi tasks;
    private final BusinessDateService businessDate;
    private final AuditApi audit;

    @Override
    public String eventType() {
        return EVENT;
    }

    @Override
    @Transactional
    public void handle(Long refundId, String payload, int attempt) {
        Map<String, Object> r = jdbc.queryForMap("select * from lms_refund where id = ? for update", refundId);
        if (!"INITIATED".equals(r.get("status"))) {
            return;
        }
        Long loanId = ((Number) r.get("loan_account_id")).longValue();
        var l = loans.find(loanId).orElseThrow();
        var acc = kyc.verifiedBankAccount(l.applicationId()).orElseThrow();
        BigDecimal amount = (BigDecimal) r.get("amount");
        String utr = cbs.disburse(l.cbsAccountNo(), amount, acc.accountNumber(), acc.ifsc(), "NEFT", "RFD-" + refundId);
        var today = businessDate.today();
        loans.bookRefund(loanId, amount, String.valueOf(refundId), today);
        jdbc.update("update lms_refund set status = 'SUCCESS', utr = ?, completed_at = now() where id = ?", utr, refundId);
        jdbc.update("update lms_closure set excess_refund = 0 where loan_account_id = ?", loanId);
        tasks.close("LMS_LOAN_REFUND", loanId, "REFUNDED", null);
        audit.record("LMS_REFUND", refundId, "SUCCESS", null, Map.of("utr", utr, "amount", amount));
    }

    @Override
    @Transactional
    public void onGiveUp(Long refundId, String payload, String lastError) {
        jdbc.update("update lms_refund set status = 'FAILED', failure_reason = ? where id = ? and status = 'INITIATED'", lastError, refundId);
    }
}
