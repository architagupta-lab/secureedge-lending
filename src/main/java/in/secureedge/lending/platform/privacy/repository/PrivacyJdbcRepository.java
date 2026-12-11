package in.secureedge.lending.platform.privacy.repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import in.secureedge.lending.platform.privacy.dto.PrivacyViews.Consent;
import in.secureedge.lending.platform.privacy.dto.PrivacyViews.Notice;
import in.secureedge.lending.platform.privacy.dto.PrivacyViews.NoticeAck;
import in.secureedge.lending.platform.privacy.dto.PrivacyViews.Purpose;
import in.secureedge.lending.platform.privacy.dto.PrivacyViews.Request;

/** SQL of the privacy module (prv_* tables). */
@Repository
@RequiredArgsConstructor
public class PrivacyJdbcRepository {

    private static final RowMapper<Notice> NOTICE = (rs, i) -> new Notice(rs.getLong("id"), rs.getInt("version"),
            rs.getString("language"), rs.getString("title"), rs.getString("body"), rs.getBoolean("placeholder"),
            rs.getDate("effective_from").toLocalDate());

    private static final RowMapper<NoticeAck> ACK = (rs, i) -> new NoticeAck(rs.getLong("id"), rs.getLong("customer_id"),
            rs.getInt("notice_version"), rs.getString("language"), rs.getString("mode"), rs.getString("reference"),
            (Long) rs.getObject("application_id"), (Long) rs.getObject("captured_by"), instant(rs.getTimestamp("acknowledged_at")));

    private static final RowMapper<Consent> CONSENT = (rs, i) -> new Consent(rs.getLong("id"), rs.getLong("customer_id"),
            rs.getString("purpose"), rs.getString("status"), rs.getString("mode"), rs.getString("reference"),
            (Integer) rs.getObject("notice_version"), (Long) rs.getObject("application_id"), rs.getString("source"),
            instant(rs.getTimestamp("given_at")), (Long) rs.getObject("given_by"), instant(rs.getTimestamp("withdrawn_at")),
            (Long) rs.getObject("withdrawn_by"), rs.getString("withdraw_reason"));

    private static final RowMapper<Request> REQUEST = (rs, i) -> new Request(rs.getLong("id"), rs.getString("request_no"),
            rs.getLong("customer_id"), rs.getString("type"), rs.getString("channel"), rs.getString("details"),
            rs.getString("status"), instant(rs.getTimestamp("received_at")), instant(rs.getTimestamp("due_at")),
            (Long) rs.getObject("created_by"), (Long) rs.getObject("summary_doc_id"), rs.getString("resolution"),
            (Long) rs.getObject("decided_by"), instant(rs.getTimestamp("decided_at")));

    private final JdbcTemplate jdbc;

    // ------------------------------------------------------------------ purposes

    public List<Purpose> purposes() {
        return jdbc.query("select code, description, withdrawable from prv_purpose where active order by sort_order",
                (rs, i) -> new Purpose(rs.getString(1), rs.getString(2), rs.getBoolean(3)));
    }

    public Optional<Purpose> purpose(String code) {
        return jdbc.query("select code, description, withdrawable from prv_purpose where active and code = ?",
                (rs, i) -> new Purpose(rs.getString(1), rs.getString(2), rs.getBoolean(3)), code).stream().findFirst();
    }

    // ------------------------------------------------------------------ notice

    /** The newest version in effect on {@code today} in the language. */
    public Optional<Notice> currentNotice(String language, LocalDate today) {
        return jdbc.query("""
                select * from prv_notice where language = ? and effective_from <= ? order by version desc limit 1""", NOTICE,
                language, java.sql.Date.valueOf(today)).stream().findFirst();
    }

    public Optional<Notice> notice(int version, String language) {
        return jdbc.query("select * from prv_notice where version = ? and language = ?", NOTICE, version, language).stream()
                .findFirst();
    }

    public int maxNoticeVersion() {
        Integer v = jdbc.queryForObject("select coalesce(max(version), 0) from prv_notice", Integer.class);
        return v == null ? 0 : v;
    }

    public Long insertNotice(int version, String language, String title, String body, LocalDate effectiveFrom, Long userId) {
        return jdbc.queryForObject("""
                insert into prv_notice (version, language, title, body, placeholder, effective_from, created_by)
                values (?, ?, ?, ?, false, ?, ?) returning id""", Long.class, version, language, title, body,
                java.sql.Date.valueOf(effectiveFrom), userId);
    }

    public Long insertAck(Long customerId, int version, String language, String mode, String reference, Long applicationId,
            Long userId, Instant at) {
        return jdbc.queryForObject("""
                insert into prv_notice_ack (customer_id, notice_version, language, mode, reference, application_id, captured_by,
                                            acknowledged_at)
                values (?, ?, ?, ?, ?, ?, ?, ?) returning id""", Long.class, customerId, version, language, mode, reference,
                applicationId, userId, Timestamp.from(at));
    }

    public List<NoticeAck> acks(Long customerId) {
        return jdbc.query("select * from prv_notice_ack where customer_id = ? order by acknowledged_at desc", ACK, customerId);
    }

    public Optional<Integer> latestAckedVersion(Long customerId) {
        return jdbc.query("select max(notice_version) from prv_notice_ack where customer_id = ?",
                (rs, i) -> (Integer) rs.getObject(1), customerId).stream().filter(java.util.Objects::nonNull).findFirst();
    }

    // ------------------------------------------------------------------ consents

    public Long insertConsent(Long customerId, String purpose, String mode, String reference, Integer noticeVersion,
            Long applicationId, String source, Long userId, Instant at) {
        return jdbc.queryForObject("""
                insert into prv_consent (customer_id, purpose, status, mode, reference, notice_version, application_id, source,
                                         given_at, given_by)
                values (?, ?, 'GIVEN', ?, ?, ?, ?, ?, ?, ?) returning id""", Long.class, customerId, purpose, mode, reference,
                noticeVersion, applicationId, source, Timestamp.from(at), userId);
    }

    public List<Consent> consents(Long customerId) {
        return jdbc.query("select * from prv_consent where customer_id = ? order by given_at desc, id desc", CONSENT, customerId);
    }

    public Optional<Consent> consent(Long id) {
        return jdbc.query("select * from prv_consent where id = ?", CONSENT, id).stream().findFirst();
    }

    /** The latest consent row of the purpose (given or withdrawn), if any. */
    public Optional<Consent> latestConsent(Long customerId, String purpose) {
        return jdbc.query("""
                select * from prv_consent where customer_id = ? and purpose = ? order by given_at desc, id desc limit 1""",
                CONSENT, customerId, purpose).stream().findFirst();
    }

    public int withdraw(Long id, Long userId, String reason, Instant at) {
        return jdbc.update("""
                update prv_consent set status = 'WITHDRAWN', withdrawn_at = ?, withdrawn_by = ?, withdraw_reason = ?
                where id = ? and status = 'GIVEN'""", Timestamp.from(at), userId, reason, id);
    }

    // ------------------------------------------------------------------ requests

    public String nextRequestNo(int year) {
        Long n = jdbc.queryForObject("select nextval('prv_request_seq')", Long.class);
        long seq = n == null ? 0L : n;
        return "DPR/" + year + "/" + String.format("%06d", seq);
    }

    public Long insertRequest(String requestNo, Long customerId, String type, String channel, String details, Instant receivedAt,
            Instant dueAt, Long userId) {
        return jdbc.queryForObject("""
                insert into prv_request (request_no, customer_id, type, channel, details, status, received_at, due_at, created_by)
                values (?, ?, ?, ?, ?, 'OPEN', ?, ?, ?) returning id""", Long.class, requestNo, customerId, type, channel,
                details, Timestamp.from(receivedAt), Timestamp.from(dueAt), userId);
    }

    public Optional<Request> request(Long id) {
        return jdbc.query("select * from prv_request where id = ?", REQUEST, id).stream().findFirst();
    }

    public List<Request> requests(Long customerId) {
        return jdbc.query("select * from prv_request where customer_id = ? order by received_at desc", REQUEST, customerId);
    }

    /** Open requests (optionally only those past their due date), oldest due first. */
    public List<Request> openRequests(boolean overdueOnly, Instant now) {
        return overdueOnly
                ? jdbc.query("select * from prv_request where status = 'OPEN' and due_at < ? order by due_at", REQUEST,
                        Timestamp.from(now))
                : jdbc.query("select * from prv_request where status = 'OPEN' order by due_at", REQUEST);
    }

    public int setSummary(Long id, Long docId) {
        return jdbc.update("update prv_request set summary_doc_id = ? where id = ? and status = 'OPEN'", docId, id);
    }

    public int decide(Long id, String status, String resolution, Long userId, Instant at) {
        return jdbc.update("""
                update prv_request set status = ?, resolution = ?, decided_by = ?, decided_at = ?
                where id = ? and status = 'OPEN'""", status, resolution, userId, Timestamp.from(at), id);
    }

    private static Instant instant(Timestamp t) {
        return t == null ? null : t.toInstant();
    }
}
