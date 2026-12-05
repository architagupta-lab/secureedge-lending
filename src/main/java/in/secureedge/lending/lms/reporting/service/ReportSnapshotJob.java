package in.secureedge.lending.lms.reporting.service;

import in.secureedge.lending.lms.reporting.repository.ReportJdbcRepository;
import in.secureedge.lending.platform.batch.api.EodJob;
import java.time.LocalDate;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * EOD #12 (Blueprint 13.1): daily MIS snapshot of every loan (status, class, DPD, bucket, balances, provision) in one
 * set-based statement; reports read it instead of the OLTP tables. Idempotent per business date.
 */
@Component
@RequiredArgsConstructor
class ReportSnapshotJob implements EodJob {

    private final ReportJdbcRepository reportJdbcRepository;

    @Override
    public int order() {
        return 110;
    }

    @Override
    public String name() {
        return "ReportSnapshotJob";
    }

    @Override
    public List<Long> items(LocalDate d) {
        return List.of(0L);
    }

    @Override
    public void process(Long ignored, LocalDate d) {
        reportJdbcRepository.deleteLoanSnapshots(d);
        reportJdbcRepository.insertLoanSnapshot(d, d);
    }
}
