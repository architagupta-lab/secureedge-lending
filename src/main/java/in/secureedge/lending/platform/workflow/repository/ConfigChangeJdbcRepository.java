package in.secureedge.lending.platform.workflow.repository;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/** SQL for cfg_change_request (maker-checker of admin configuration). */
@Repository
@RequiredArgsConstructor
public class ConfigChangeJdbcRepository {

    /** A row as stored; {@code payload} is the jsonb as text. */
    public record Row(Long id, String configType, String configKey, String action, String payload, String reason, String status,
            Long requestedBy, String requestedByName, Timestamp requestedAt, Long decidedBy, String decidedByName,
            Timestamp decidedAt, String decisionRemarks) {
    }

    private static final String SELECT = """
            select c.id, c.config_type, c.config_key, c.action, c.payload::text, c.reason, c.status,
                   c.requested_by, ru.username, c.requested_at, c.decided_by, du.username, c.decided_at, c.decision_remarks
            from cfg_change_request c
            left join sec_user ru on ru.id = c.requested_by
            left join sec_user du on du.id = c.decided_by
            """;

    private static final RowMapper<Row> MAPPER = (rs, i) -> new Row(rs.getLong(1), rs.getString(2), rs.getString(3),
            rs.getString(4), rs.getString(5), rs.getString(6), rs.getString(7), rs.getLong(8), rs.getString(9),
            rs.getTimestamp(10), rs.getObject(11) == null ? null : rs.getLong(11), rs.getString(12), rs.getTimestamp(13),
            rs.getString(14));

    private final JdbcTemplate jdbc;

    public Long insert(String configType, String configKey, String action, String payloadJson, String reason, Long makerId,
            Timestamp at) {
        return jdbc.queryForObject("""
                insert into cfg_change_request (config_type, config_key, action, payload, reason, status, requested_by, requested_at)
                values (?, ?, ?, ?::jsonb, ?, 'PENDING', ?, ?) returning id""", Long.class,
                configType, configKey, action, payloadJson, reason, makerId, at);
    }

    public Optional<Row> find(Long id) {
        return jdbc.query(SELECT + " where c.id = ?", MAPPER, id).stream().findFirst();
    }

    /** Locks the row so two checkers cannot decide the same change; empty when it does not exist. */
    public Optional<Row> lock(Long id) {
        return jdbc.query("""
                select c.id, c.config_type, c.config_key, c.action, c.payload::text, c.reason, c.status,
                       c.requested_by, null, c.requested_at, c.decided_by, null, c.decided_at, c.decision_remarks
                from cfg_change_request c where c.id = ? for update""", MAPPER, id).stream().findFirst();
    }

    public List<Row> findAll(String status, String configType) {
        StringBuilder sql = new StringBuilder(SELECT).append(" where 1 = 1");
        List<Object> args = new ArrayList<>();
        if (status != null) {
            sql.append(" and c.status = ?");
            args.add(status);
        }
        if (configType != null) {
            sql.append(" and c.config_type = ?");
            args.add(configType);
        }
        sql.append(" order by c.id desc limit 200");
        return jdbc.query(sql.toString(), MAPPER, args.toArray());
    }

    public void markDecided(Long id, String status, Long decidedBy, Timestamp at, String remarks) {
        jdbc.update("""
                update cfg_change_request set status = ?, decided_by = ?, decided_at = ?, decision_remarks = ?
                where id = ? and status = 'PENDING'""", status, decidedBy, at, remarks, id);
    }
}
