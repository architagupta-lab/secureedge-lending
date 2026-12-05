package in.secureedge.lending.platform.integration.repository;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * SQL moved unchanged out of EodPreCheckJob: same statements, same parameters, same results.
 */
@Repository
@RequiredArgsConstructor
public class OutboxJdbcRepository {

    private final JdbcTemplate jdbc;

    public Long countPendingCbsEvents() {
        return jdbc.queryForObject("""
                select count(*) from int_outbox where status = 'PENDING' and event_type in ('CBS_DISBURSE','CBS_REFUND')""", Long.class);
    }
}
