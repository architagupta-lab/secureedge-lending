package in.secureedge.lending.lms.repayment.service;

import in.secureedge.lending.lms.repayment.repository.NachJdbcRepository;
import in.secureedge.lending.lms.charges.api.ChargeApi;
import in.secureedge.lending.lms.loanaccount.api.LoanAccountApi;
import in.secureedge.lending.platform.audit.api.AuditApi;
import in.secureedge.lending.platform.batch.api.EodJob;
import in.secureedge.lending.platform.common.security.UserContext;
import in.secureedge.lending.platform.common.exception.BusinessException;
import in.secureedge.lending.platform.integration.api.NachPort;
import in.secureedge.lending.platform.communication.api.CommunicationApi;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * NACH / UPI AutoPay (Blueprint 5.1.3, 13.1 #3): presents due instalments on the due date, re-presents a bounce
 * after N days (max attempts), and processes the sponsor bank's response: SUCCESS -> receipt (mode NACH,
 * idempotent per presentation); BOUNCED -> bounce charge + SMS.
 */
@Service
@RequiredArgsConstructor
public class NachService implements EodJob {

    private final NachJdbcRepository nachJdbcRepository;
    private final LoanAccountApi loans;
    private final ChargeApi charges;
    private final ReceiptService receipts;
    private final NachPort nach;
    private final CommunicationApi communication;
    private final in.secureedge.lending.platform.batch.api.BusinessDateService dates;
    private final AuditApi audit;

    @Value("${secureedge.lms.nach.represent-after-days:3}")
    private int representAfterDays;

    @Value("${secureedge.lms.nach.max-attempts:2}")
    private int maxAttempts;

    public record Response(Long presentationId, String status, String reasonCode, String utr) {
    }

    // ------------------------------------------------------------------ EOD #3 MandatePresentationJob

    @Override
    public int order() {
        return 30;
    }

    @Override
    public String name() {
        return "MandatePresentationJob";
    }

    @Override
    public List<Long> items(LocalDate businessDate) {
        return loans.servicedLoanIds();
    }

    @Override
    @Transactional
    public void process(Long loanId, LocalDate date) {
        var loan = loans.find(loanId).orElseThrow();
        if (loan.umrn() == null) {
            return;
        }
        for (var d : loans.openDues(loanId)) {
            BigDecimal amount = d.interestOutstanding().add(d.principalOutstanding());
            Map<String, Object> last = nachJdbcRepository.findLastPresentation(loanId, d.installmentNo());
            int attempt;
            if (last == null) {
                if (!d.dueDate().equals(date)) {
                    continue; // first presentation on the due date only
                }
                attempt = 1;
            } else if ("BOUNCED".equals(last.get("status")) && (int) last.get("attempt") < maxAttempts
                    && !((LocalDate) last.get("date")).plusDays(representAfterDays).isAfter(date)) {
                attempt = (int) last.get("attempt") + 1;
            } else {
                continue;
            }
            Long id = nachJdbcRepository.upsertPresentation(loanId, d.installmentNo(), attempt, loan.umrn(), loan.mandateType(), amount, date);
            String ack = nach.present("NP-" + id, loan.umrn(), amount, date);
            nachJdbcRepository.updatePresentationBatchRef(ack, id);
        }
    }

    // ------------------------------------------------------------------ responses

    /** Processes sponsor-bank results (file or webhook). Idempotent per presentation. @return processed count */
    @Transactional
    public int ingest(List<Response> responses) {
        int n = 0;
        for (Response r : responses) {
            Map<String, Object> p = nachJdbcRepository.lockPresentation(r.presentationId());
            if (p == null) {
                throw new BusinessException("NACH-404", "Unknown presentation " + r.presentationId());
            }
            if (!"PRESENTED".equals(p.get("status"))) {
                continue; // duplicate response line
            }
            Long loanId = (Long) p.get("loan");
            var loan = loans.find(loanId).orElseThrow();
            if ("SUCCESS".equals(r.status())) {
                var posted = receipts.post(loanId, (BigDecimal) p.get("amount"), "NACH", (LocalDate) p.get("date"),
                        r.utr(), "NACH-" + r.presentationId(), UserContext.system());
                nachJdbcRepository.markPresentationSuccess(r.utr(), posted.receipt().getId(), r.presentationId());
            } else if ("BOUNCED".equals(r.status())) {
                nachJdbcRepository.markPresentationBounced(r.reasonCode(), r.presentationId());
                charges.levy(loanId, loan.productCode(), "BOUNCE_CHARGE", "BOUNCE:" + r.presentationId(),
                        (BigDecimal) p.get("amount"), (LocalDate) p.get("date"));
                // Blueprint 16.4 bounce: SMS + WhatsApp with UPI link + voice bot (PTP capture)
                var facts = loans.communicationFacts(loanId, dates.today());
                BigDecimal owed = facts.overdue().signum() > 0 ? facts.overdue() : (BigDecimal) p.get("amount");
                communication.onEvent(CommunicationApi.Trigger.BOUNCE, facts.with(Map.of("amount",
                        ((BigDecimal) p.get("amount")).toPlainString(), "payAmount", owed.toPlainString())),
                        "NACH-" + r.presentationId());
            } else {
                throw new BusinessException("NACH-101", "Status must be SUCCESS or BOUNCED");
            }
            audit.record("LMS_NACH", r.presentationId(), r.status(), null, Map.of("loanNo", loan.loanNo(),
                    "installment", p.get("inst"), "reason", String.valueOf(r.reasonCode())));
            n++;
        }
        return n;
    }

    /** Presentations awaiting the sponsor bank's result (ops fallback screen). */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> pending() {
        return nachJdbcRepository.findPresentedForResponse();
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> list(Long loanId) {
        return nachJdbcRepository.findPresentationsByLoanAccountId(loanId);
    }
}
