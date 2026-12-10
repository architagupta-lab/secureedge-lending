package in.secureedge.lending.lms.reporting.service;

import in.secureedge.lending.lms.reporting.repository.RegulatoryReturnJdbcRepository;
import in.secureedge.lending.platform.batch.api.EodJob;
import in.secureedge.lending.platform.batch.api.MonthEndApi;
import java.time.LocalDate;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Month-end RegulatoryReturnsJob (Blueprint 13.1b): one item per active return, generated as at the month-end (see
 * {@link MonthEndApi}). Runs after the portfolio snapshot (#12) and the CIC file, whose data it reads. A report that fails is
 * recorded on its run and can be generated again; it does not stop the EOD or the business date from rolling.
 */
@Component
@RequiredArgsConstructor
class RegulatoryReturnsJob implements EodJob {

    static final String NAME = "RegulatoryReturnsJob";

    private final RegulatoryReturnService service;
    private final RegulatoryReturnJdbcRepository returns;
    private final MonthEndApi monthEnd;

    @Override
    public int order() {
        return 118;
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public List<Long> items(LocalDate d) {
        return monthEnd.asOf(NAME, d) == null ? List.of() : returns.findActiveIds();
    }

    @Override
    public void process(Long returnId, LocalDate d) {
        service.generateForMonthEnd(returnId, monthEnd.asOf(NAME, d));
    }
}
