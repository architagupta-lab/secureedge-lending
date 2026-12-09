package in.secureedge.lending.lms.recompute.repository;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class RecomputeRunJdbcRepository {

    private final JdbcTemplate jdbc;

    public Long insert(Long loanId, LocalDate from, LocalDate businessDate, String trigger, String ref, String status,
            String reason, String summaryJson, Long by) {
        return jdbc.queryForObject("""
                insert into lms_recompute_run (loan_account_id, from_date, business_date, trigger_type, trigger_ref, status, reason,
                  summary, requested_by) values (?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?) returning id""", Long.class, loanId, from,
                businessDate, trigger, ref, status, reason, summaryJson, by);
    }

    public List<Map<String, Object>> list(Long loanId) {
        return jdbc.queryForList("""
                select id, from_date, business_date, trigger_type, trigger_ref, status, reason, summary::text as summary,
                       requested_by, created_at from lms_recompute_run where loan_account_id = ? order by id desc limit 100""", loanId);
    }
}
