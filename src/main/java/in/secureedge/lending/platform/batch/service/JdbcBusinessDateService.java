package in.secureedge.lending.platform.batch.service;

import in.secureedge.lending.platform.batch.api.BusinessDateService;
import java.time.LocalDate;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/** Reads the single current row of bat_business_date (OPEN, or EOD while end of day holds the day). */
@Service
@RequiredArgsConstructor
class JdbcBusinessDateService implements BusinessDateService {

    private final JdbcTemplate jdbc;

    @Override
    public LocalDate today() {
        return jdbc.queryForObject(
                "select business_date from bat_business_date where status in ('OPEN', 'EOD')", LocalDate.class);
    }

    @Override
    public boolean isLocked() {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "select status = 'EOD' from bat_business_date where status in ('OPEN', 'EOD')", Boolean.class));
    }
}
