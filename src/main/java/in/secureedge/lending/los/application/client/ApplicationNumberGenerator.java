package in.secureedge.lending.los.application.client;

import java.time.LocalDate;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Generates LOS/{branchCode}/{year}/{6-digit running no}, e.g. LOS/PAT001/2026/000123.
 * One atomic UPSERT per call, so parallel requests never get the same number.
 */
@Component
@RequiredArgsConstructor
public class ApplicationNumberGenerator {

    private final JdbcTemplate jdbc;

    public String next(String branchCode, LocalDate businessDate) {
        int year = businessDate.getYear();
        Long next = jdbc.queryForObject("""
                insert into los_application_counter (branch_code, year, last_no) values (?, ?, 1)
                on conflict (branch_code, year) do update set last_no = los_application_counter.last_no + 1
                returning last_no""", Long.class, branchCode, year);
        return "LOS/%s/%d/%06d".formatted(branchCode, year, next);
    }
}
