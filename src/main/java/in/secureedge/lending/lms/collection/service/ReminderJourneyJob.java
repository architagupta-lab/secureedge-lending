package in.secureedge.lending.lms.collection.service;

import in.secureedge.lending.lms.loanaccount.api.LoanAccountApi;
import in.secureedge.lending.platform.batch.api.EodJob;
import in.secureedge.lending.platform.communication.api.CommunicationApi;
import java.time.LocalDate;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * EOD #11 (Blueprint 13.1 / 16.4): evaluates the reminder and collection journey for every serviced loan - due - N
 * reminders and DPD-bucket contacts - after DPD and collection allocation have run. Messages are queued for the next
 * morning and sent only inside their permitted window. Idempotent: every message has a dedupe key.
 */
@Component
@RequiredArgsConstructor
class ReminderJourneyJob implements EodJob {

    private final LoanAccountApi loans;
    private final CommunicationApi communication;
    private final JdbcTemplate jdbc;

    @Override
    public int order() {
        return 85;
    }

    @Override
    public String name() {
        return "ReminderJourneyJob";
    }

    @Override
    public List<Long> items(LocalDate d) {
        return loans.servicedLoanIds();
    }

    @Override
    @Transactional
    public void process(Long loanId, LocalDate date) {
        var facts = loans.communicationFacts(loanId, date);
        boolean riskNeeded = facts.dpd() > 0 || facts.nextDueDate() != null && !facts.nextDueDate().isAfter(date.plusDays(8));
        if (riskNeeded) {
            int bounces = count(jdbc.queryForObject("""
                    select count(*) from lms_nach_presentation where loan_account_id = ? and status = 'BOUNCED'
                    and presentation_date > ?""", Integer.class, loanId, date.minusDays(180)));
            int broken = count(jdbc.queryForObject("""
                    select count(*) from lms_collection_activity a join lms_collection_case c on c.id = a.case_id
                    where c.loan_account_id = ? and a.type = 'PTP' and a.ptp_status = 'BROKEN' and a.ptp_date > ?""",
                    Integer.class, loanId, date.minusDays(180)));
            facts = facts.withRisk(bounces, broken);
        }
        communication.evaluateDaily(facts, date);
    }

    private static int count(Integer n) {
        return n == null ? 0 : n;
    }
}
