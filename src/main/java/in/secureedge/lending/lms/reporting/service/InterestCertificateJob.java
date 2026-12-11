package in.secureedge.lending.lms.reporting.service;

import in.secureedge.lending.platform.batch.api.EodJob;
import in.secureedge.lending.platform.batch.api.MonthEndApi;
import java.time.LocalDate;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Year-end (N6, Blueprint 13.1b): after the financial year ends on 31 March, stores an interest certificate for every loan that
 * paid interest in it, closed loans included. Runs on the EOD of 31 March, or on the first EOD of April when that one was missed
 * (same rule as the other month-end jobs). A loan that already has the certificate is skipped, so a re-run adds nothing.
 * Nothing is sent to the customer: staff or the customer channel download it from the loan's documents.
 */
@Component
@RequiredArgsConstructor
class InterestCertificateJob implements EodJob {

    static final String NAME = "InterestCertificateJob";

    private final CustomerDocumentService documents;
    private final MonthEndApi monthEnd;

    @Override
    public int order() {
        return 120;
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public List<Long> items(LocalDate d) {
        LocalDate asOf = monthEnd.asOf(NAME, d);
        return asOf == null || asOf.getMonthValue() != 3 ? List.of() : documents.loansWithInterestPaid(asOf.getYear());
    }

    /** The financial year ends in March of the business date's year: 31 March itself, or the catch-up in April. */
    @Override
    public void process(Long loanId, LocalDate d) {
        documents.issueInterestCertificate(loanId, d.getYear());
    }
}
