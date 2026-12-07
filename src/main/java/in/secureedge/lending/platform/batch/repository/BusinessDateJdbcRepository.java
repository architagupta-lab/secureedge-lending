package in.secureedge.lending.platform.batch.repository;

import java.time.LocalDate;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * SQL moved unchanged out of JdbcBusinessDateService: same statements, same parameters, same results.
 */
@Repository
@RequiredArgsConstructor
public class BusinessDateJdbcRepository {

    private final JdbcTemplate jdbc;

    public LocalDate getBusinessDate() {
        return jdbc.queryForObject("select business_date from bat_business_date where status in ('OPEN', 'EOD')", LocalDate.class);
    }

    public Boolean isEodRunning() {
        return jdbc.queryForObject("select status = 'EOD' from bat_business_date where status in ('OPEN', 'EOD')", Boolean.class);
    }
}
