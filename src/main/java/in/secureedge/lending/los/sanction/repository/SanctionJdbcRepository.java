package in.secureedge.lending.los.sanction.repository;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * SQL moved unchanged out of SanctionService: same statements, same parameters, same results.
 */
@Repository
@RequiredArgsConstructor
public class SanctionJdbcRepository {

    private final JdbcTemplate jdbc;

    public Long upsertApplicationCounter(String branchCode, int year) {
        return jdbc.queryForObject("""
                insert into los_application_counter (branch_code, year, last_no) values (?, ?, 1)
                on conflict (branch_code, year) do update set last_no = los_application_counter.last_no + 1
                returning last_no""", Long.class, branchCode, year);
    }
}
