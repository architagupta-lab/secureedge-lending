package in.secureedge.lending.lms.reporting.service;

import in.secureedge.lending.platform.batch.api.EodJob;
import in.secureedge.lending.platform.common.security.UserContext;
import java.time.LocalDate;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Month-end (Blueprint 13.1 extras): produces the CIC bureau file as of the last calendar day of the month
 * (after the snapshot). Stored like any report (requested_by 0 = system); users with REPORT:REGULATORY download it.
 */
@Component
@RequiredArgsConstructor
class BureauReportingFileJob implements EodJob {

    private final ReportService reports;
    private final JdbcTemplate jdbc;

    @Override
    public int order() {
        return 115;
    }

    @Override
    public String name() {
        return "BureauReportingFileJob";
    }

    @Override
    public List<Long> items(LocalDate d) {
        return d.getDayOfMonth() == d.lengthOfMonth() ? List.of(0L) : List.of();
    }

    @Override
    public void process(Long ignored, LocalDate d) {
        Long id = jdbc.queryForObject("""
                insert into rpt_report_request (report_code, params, status, requested_by, requested_at)
                values ('CIC_FILE', ?::jsonb, 'QUEUED', 0, now()) returning id""", Long.class, "{\"asOf\":\"" + d + "\"}");
        reports.execute(id, UserContext.system());
    }
}
