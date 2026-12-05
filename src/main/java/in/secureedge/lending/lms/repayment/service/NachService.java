package in.secureedge.lending.lms.repayment.service;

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
import org.springframework.jdbc.core.JdbcTemplate;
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

    private final JdbcTemplate jdbc;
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
            Map<String, Object> last = jdbc.query("""
                    select attempt, status, presentation_date from lms_nach_presentation
                    where loan_account_id = ? and installment_no = ? order by attempt desc limit 1""",
                    rs -> rs.next() ? Map.<String, Object>of("attempt", rs.getInt(1), "status", rs.getString(2),
                            "date", rs.getDate(3).toLocalDate()) : null, loanId, d.installmentNo());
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
            Long id = jdbc.queryForObject("""
                    insert into lms_nach_presentation (loan_account_id, installment_no, attempt, umrn, mandate_type, amount,
                      presentation_date, status) values (?, ?, ?, ?, ?, ?, ?, 'PRESENTED')
                    on conflict (loan_account_id, installment_no, attempt) do update set status = lms_nach_presentation.status
                    returning id""", Long.class, loanId, d.installmentNo(), attempt, loan.umrn(), loan.mandateType(), amount, date);
            String ack = nach.present("NP-" + id, loan.umrn(), amount, date);
            jdbc.update("update lms_nach_presentation set batch_ref = ? where id = ?", ack, id);
        }
    }

    // ------------------------------------------------------------------ responses

    /** Processes sponsor-bank results (file or webhook). Idempotent per presentation. @return processed count */
    @Transactional
    public int ingest(List<Response> responses) {
        int n = 0;
        for (Response r : responses) {
            Map<String, Object> p = jdbc.query("""
                    select loan_account_id, installment_no, amount, presentation_date, status from lms_nach_presentation
                    where id = ? for update""", rs -> rs.next() ? Map.<String, Object>of("loan", rs.getLong(1), "inst",
                    rs.getInt(2), "amount", rs.getBigDecimal(3), "date", rs.getDate(4).toLocalDate(), "status",
                    rs.getString(5)) : null, r.presentationId());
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
                jdbc.update("update lms_nach_presentation set status = 'SUCCESS', utr = ?, receipt_id = ?, responded_at = now() where id = ?",
                        r.utr(), posted.receipt().getId(), r.presentationId());
            } else if ("BOUNCED".equals(r.status())) {
                jdbc.update("update lms_nach_presentation set status = 'BOUNCED', return_reason = ?, responded_at = now() where id = ?",
                        r.reasonCode(), r.presentationId());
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
        return jdbc.queryForList("""
                select p.id, p.loan_account_id, l.loan_no, p.installment_no, p.attempt, p.mandate_type, p.amount,
                       p.presentation_date, p.batch_ref
                from lms_nach_presentation p join lms_loan_account l on l.id = p.loan_account_id
                where p.status = 'PRESENTED' order by p.presentation_date, p.id limit 500""");
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> list(Long loanId) {
        return jdbc.queryForList("""
                select id, installment_no, attempt, mandate_type, amount, presentation_date, status, return_reason, utr,
                       receipt_id, responded_at from lms_nach_presentation where loan_account_id = ? order by id desc""", loanId);
    }
}
