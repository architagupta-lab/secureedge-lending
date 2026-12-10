package in.secureedge.lending.platform.privacy.repository;

import in.secureedge.lending.platform.privacy.dto.PrivacyViews.Breach;
import in.secureedge.lending.platform.privacy.dto.PrivacyViews.LogTable;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/** SQL for erasure records, the breach register and the log retention view. */
@Repository
@RequiredArgsConstructor
public class PrivacyOpsJdbcRepository {

    private static final RowMapper<Breach> BREACH = (rs, i) -> new Breach(rs.getLong("id"), rs.getString("breach_no"),
            rs.getString("title"), rs.getString("description"), rs.getString("nature"), rs.getString("data_categories"),
            rs.getString("location"), instant(rs.getTimestamp("occurred_from")), instant(rs.getTimestamp("occurred_to")),
            instant(rs.getTimestamp("discovered_at")), instant(rs.getTimestamp("report_due_at")),
            (Integer) rs.getObject("estimated_affected"), rs.getString("likely_impact"), rs.getString("mitigation"),
            rs.getString("contact_person"), rs.getString("status"), instant(rs.getTimestamp("board_intimated_at")),
            rs.getString("board_intimation_ref"), (Long) rs.getObject("board_report_doc_id"),
            instant(rs.getTimestamp("board_reported_at")), rs.getString("board_report_ref"),
            instant(rs.getTimestamp("customers_notified_at")), rs.getInt("customers_notified"), rs.getInt("customers_to_contact"),
            (Long) rs.getObject("created_by"), (Long) rs.getObject("closed_by"), instant(rs.getTimestamp("closed_at")),
            rs.getString("closure_notes"));

    private final JdbcTemplate jdbc;

    // ------------------------------------------------------------------ erasure

    public boolean isErased(Long customerId) {
        Long n = jdbc.queryForObject("select count(*) from prv_erasure where customer_id = ?", Long.class, customerId);
        return n != null && n > 0;
    }

    public void insertErasure(Long customerId, String trigger, Long requestId, Instant at, Long userId, String detail) {
        jdbc.update("""
                insert into prv_erasure (customer_id, trigger, request_id, erased_at, erased_by, detail)
                values (?, ?, ?, ?, ?, ?)""", customerId, trigger, requestId, Timestamp.from(at), userId, detail);
    }

    public boolean hasOpenRequest(Long customerId) {
        Long n = jdbc.queryForObject("select count(*) from prv_request where customer_id = ? and status = 'OPEN' and type <> 'ERASURE'",
                Long.class, customerId);
        return n != null && n > 0;
    }

    // ------------------------------------------------------------------ breaches

    public String nextBreachNo(int year) {
        Long n = jdbc.queryForObject("select nextval('prv_breach_seq')", Long.class);
        long seq = n == null ? 0L : n;
        return "PDB/" + year + "/" + String.format("%04d", seq);
    }

    public Long insertBreach(String no, String title, String description, String nature, String categories, String location,
            Instant from, Instant to, Instant discoveredAt, Instant dueAt, Integer estimated, String impact, String mitigation,
            String contact, Long userId) {
        return jdbc.queryForObject("""
                insert into prv_breach (breach_no, title, description, nature, data_categories, location, occurred_from,
                    occurred_to, discovered_at, report_due_at, estimated_affected, likely_impact, mitigation, contact_person,
                    status, created_by)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'OPEN', ?) returning id""", Long.class, no, title, description,
                nature, categories, location, ts(from), ts(to), ts(discoveredAt), ts(dueAt), estimated, impact, mitigation, contact,
                userId);
    }

    public Optional<Breach> breach(Long id) {
        return jdbc.query("select * from prv_breach where id = ?", BREACH, id).stream().findFirst();
    }

    public List<Breach> breaches(boolean openOnly) {
        return openOnly
                ? jdbc.query("select * from prv_breach where status <> 'CLOSED' order by discovered_at desc", BREACH)
                : jdbc.query("select * from prv_breach order by discovered_at desc", BREACH);
    }

    /** Not yet reported to the Board and due before {@code before}. */
    public List<Breach> reportDueBefore(Instant before) {
        return jdbc.query("select * from prv_breach where status in ('OPEN','BOARD_INTIMATED') and report_due_at < ? order by report_due_at",
                BREACH, ts(before));
    }

    public int update(Long id, String impact, String mitigation, Integer estimated) {
        return jdbc.update("""
                update prv_breach set likely_impact = coalesce(?, likely_impact), mitigation = coalesce(?, mitigation),
                       estimated_affected = coalesce(?, estimated_affected) where id = ?""", impact, mitigation, estimated, id);
    }

    public int addCustomer(Long breachId, Long customerId) {
        return jdbc.update("insert into prv_breach_customer (breach_id, customer_id) values (?, ?) on conflict do nothing",
                breachId, customerId);
    }

    public List<Long> customersToNotify(Long breachId) {
        return jdbc.queryForList("select customer_id from prv_breach_customer where breach_id = ? and notified_at is null",
                Long.class, breachId);
    }

    public int countCustomers(Long breachId) {
        Integer n = jdbc.queryForObject("select count(*) from prv_breach_customer where breach_id = ?", Integer.class, breachId);
        return n == null ? 0 : n;
    }

    public int markNotified(Long breachId, Long customerId, String channel, Instant at) {
        return jdbc.update("update prv_breach_customer set notified_at = ?, channel = ? where breach_id = ? and customer_id = ?",
                ts(at), channel, breachId, customerId);
    }

    public int recordNotice(Long breachId, int notified, int toContact, Instant at) {
        return jdbc.update("""
                update prv_breach set customers_notified = customers_notified + ?, customers_to_contact = ?,
                       customers_notified_at = ? where id = ?""", notified, toContact, ts(at), breachId);
    }

    public int intimate(Long id, String ref, Instant at) {
        return jdbc.update("""
                update prv_breach set status = 'BOARD_INTIMATED', board_intimated_at = ?, board_intimation_ref = ?
                where id = ? and status = 'OPEN'""", ts(at), ref, id);
    }

    public int reported(Long id, Long docId, String ref, Instant at) {
        return jdbc.update("""
                update prv_breach set status = 'REPORTED', board_report_doc_id = ?, board_report_ref = ?, board_reported_at = ?
                where id = ? and status in ('OPEN','BOARD_INTIMATED')""", docId, ref, ts(at), id);
    }

    public int close(Long id, String notes, Long userId, Instant at) {
        return jdbc.update("""
                update prv_breach set status = 'CLOSED', closure_notes = ?, closed_by = ?, closed_at = ?
                where id = ? and status = 'REPORTED'""", notes, userId, ts(at), id);
    }

    // ------------------------------------------------------------------ logs

    /** Log tables kept for at least a year: rows, oldest entry, rows older than a year. */
    public List<LogTable> logTables(Instant oneYearAgo) {
        Timestamp t = ts(oneYearAgo);
        return List.of(
                jdbc.queryForObject("select count(*), min(at), count(*) filter (where at < ?) from aud_audit_log",
                        (rs, i) -> log("aud_audit_log", "Audit trail (append-only)", rs), t),
                jdbc.queryForObject("select count(*), min(at), count(*) filter (where at < ?) from aud_login_log",
                        (rs, i) -> log("aud_login_log", "Login log (append-only)", rs), t),
                jdbc.queryForObject("select count(*), min(at), count(*) filter (where at < ?) from int_api_log",
                        (rs, i) -> log("int_api_log", "Integration calls (masked; delete blocked for a year)", rs), t),
                jdbc.queryForObject("select count(*), min(sent_at), count(*) filter (where sent_at < ?) from ntf_notification",
                        (rs, i) -> log("ntf_notification", "Messages sent (masked recipient)", rs), t));
    }

    private static LogTable log(String table, String description, java.sql.ResultSet rs) throws java.sql.SQLException {
        return new LogTable(table, description, rs.getLong(1), instant(rs.getTimestamp(2)), rs.getLong(3));
    }

    private static Timestamp ts(Instant i) {
        return i == null ? null : Timestamp.from(i);
    }

    private static Instant instant(Timestamp t) {
        return t == null ? null : t.toInstant();
    }
}
