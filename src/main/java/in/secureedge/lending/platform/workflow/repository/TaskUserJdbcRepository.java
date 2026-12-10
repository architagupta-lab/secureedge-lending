package in.secureedge.lending.platform.workflow.repository;

import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Who a task can be reassigned to (read-only look at users and their roles). */
@Repository
@RequiredArgsConstructor
public class TaskUserJdbcRepository {

    private final JdbcTemplate jdbc;

    public record Assignee(Long id, String username, Long branchId, boolean active, List<String> roles) {
    }

    public Optional<Assignee> find(Long userId) {
        return jdbc.query("select id, username, branch_id, status from sec_user where id = ?", rs -> {
            if (!rs.next()) {
                return Optional.<Assignee>empty();
            }
            List<String> roles = jdbc.queryForList("""
                    select r.code from sec_user_role ur join sec_role r on r.id = ur.role_id where ur.user_id = ?""", String.class, userId);
            return Optional.of(new Assignee(rs.getLong(1), rs.getString(2), rs.getLong(3), "ACTIVE".equals(rs.getString(4)), roles));
        }, userId);
    }
}
