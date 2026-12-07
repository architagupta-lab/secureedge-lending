package in.secureedge.lending.platform.accounting.service;

import in.secureedge.lending.platform.accounting.repository.AccountingJdbcRepository;
import in.secureedge.lending.platform.batch.api.EodJob;
import in.secureedge.lending.platform.integration.api.CbsPort;
import java.time.LocalDate;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * EOD #10 (Blueprint 13.1): aggregates unposted GL entries (value date <= business date) by GL code, branch and
 * side, sends one balanced batch to CBS, marks the entries posted. Idempotent: CBS de-duplicates on the batch
 * ref and only unposted rows are picked.
 */
@Component
@RequiredArgsConstructor
class GlPostingJob implements EodJob {

    private final AccountingJdbcRepository accountingJdbcRepository;
    private final CbsPort cbs;

    @Override
    public int order() {
        return 100;
    }

    @Override
    public String name() {
        return "GlPostingJob";
    }

    @Override
    public List<Long> items(LocalDate businessDate) {
        Long n = accountingJdbcRepository.countUnpostedGlEntries(businessDate);
        return n == null || n == 0 ? List.of() : List.of(0L); // one batch per business date
    }

    @Override
    public void process(Long ignored, LocalDate businessDate) {
        List<CbsPort.GlLine> lines = accountingJdbcRepository.findUnpostedGlTotals(businessDate);
        String batch = "GL-" + businessDate;
        String ref = cbs.postJournal(batch, businessDate, lines);
        accountingJdbcRepository.markGlEntriesPosted(ref, businessDate);
    }
}
