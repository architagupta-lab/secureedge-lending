package in.secureedge.lending.platform.user.repository;

import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * SQL moved unchanged out of UserService: same statements, same parameters, same results.
 */
@Repository
@RequiredArgsConstructor
public class UserJdbcRepository {

    private final JdbcTemplate jdbc;

    public List<Long> findActiveUserIdsByRole(String roleCode) {
        return jdbc.queryForList("""
                select u.id from sec_user u join sec_user_role ur on ur.user_id = u.id join sec_role r on r.id = ur.role_id
                where r.code = ? and u.status = 'ACTIVE' order by u.id""", Long.class, roleCode);
    }
}
