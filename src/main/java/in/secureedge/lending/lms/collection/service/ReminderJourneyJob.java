package in.secureedge.lending.lms.collection.service;

import in.secureedge.lending.lms.collection.repository.CollectionJdbcRepository;
import in.secureedge.lending.lms.loanaccount.api.LoanAccountApi;
import in.secureedge.lending.platform.batch.api.EodJob;
import in.secureedge.lending.platform.communication.api.CommunicationApi;
import java.time.LocalDate;
import java.util.List;
import lombok.RequiredArgsConstructor;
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
    private final CollectionJdbcRepository collectionJdbcRepository;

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
            int bounces = count(collectionJdbcRepository.countBouncesSince(loanId, date.minusDays(180)));
            int broken = count(collectionJdbcRepository.countBrokenPromisesSince(loanId, date.minusDays(180)));
            facts = facts.withRisk(bounces, broken);
        }
        communication.evaluateDaily(facts, date);
    }

    private static int count(Integer n) {
        return n == null ? 0 : n;
    }
}
