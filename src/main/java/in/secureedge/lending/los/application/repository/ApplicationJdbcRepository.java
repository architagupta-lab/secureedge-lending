package in.secureedge.lending.los.application.repository;

import java.sql.Timestamp;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * SQL moved unchanged out of ApplicationNumberGenerator, StaleDraftJob: same statements, same parameters, same results.
 */
@Repository
@RequiredArgsConstructor
public class ApplicationJdbcRepository {

    private final JdbcTemplate jdbc;

    public Long upsertApplicationCounter(String branchCode, int year) {
        return jdbc.queryForObject("""
                insert into los_application_counter (branch_code, year, last_no) values (?, ?, 1)
                on conflict (branch_code, year) do update set last_no = los_application_counter.last_no + 1
                returning last_no""", Long.class, branchCode, year);
    }

    public List<Long> findStaleDraftIds(Timestamp value) {
        return jdbc.queryForList("select id from los_application where status = 'DRAFT' and coalesce(updated_at, created_at) < ? order by id", Long.class,
                value);
    }
}
