package in.secureedge.lending.platform.audit.service;

import in.secureedge.lending.platform.audit.config.AuditRetentionProperties;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPOutputStream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * Exports audit rows older than the archive age to gzip NDJSON files and records each file (rows, id range, SHA-256) in
 * {@code aud_archive_run}. Rows are only copied: the live table stays complete until a DBA purges rows past the retention
 * period (deploy/db/audit-purge.sql, which refuses anything not covered by an archive run). Safe to run again: it continues
 * after the highest archived id.
 */
@Slf4j
@Service
@EnableConfigurationProperties(AuditRetentionProperties.class)
@RequiredArgsConstructor
public class AuditArchiveService {

    private final JdbcTemplate jdbc;
    private final AuditRetentionProperties props;
    private final Clock clock;

    @Scheduled(cron = "${secureedge.audit.retention.archive-cron:0 30 2 1 * *}", zone = "Asia/Kolkata")
    void scheduledArchive() {
        try {
            int files = archiveDue();
            log.info("Audit archive run finished: {} file(s) written", files);
        } catch (RuntimeException e) {
            log.error("Audit archive run failed", e);
        }
    }

    /** Archives every full batch of rows older than the archive age; returns the number of files written. */
    public int archiveDue() {
        Instant cutoff = clock.instant().atZone(ZoneOffset.UTC).minusMonths(props.archiveAfterMonths()).minusDays(1).toInstant();
        // one extra day: ids are handed out in blocks, so id order and time order can differ by minutes near the cutoff
        int files = 0;
        while (archiveBatch(cutoff)) {
            files++;
        }
        return files;
    }

    private boolean archiveBatch(Instant cutoff) {
        Long last = jdbc.queryForObject("select coalesce(max(to_id), 0) from aud_archive_run", Long.class);
        List<Map<String, Object>> rows = jdbc.queryForList("""
                select id, entity_type, entity_id, action, old_value::text as old_value, new_value::text as new_value, user_id, username,
                       role, ip, device, trace_id, at
                  from aud_audit_log where id > ? and at < ? order by id limit ?""", last, Timestamp.from(cutoff), props.batchSize());
        if (rows.isEmpty()) {
            return false;
        }
        long from = ((Number) rows.get(0).get("id")).longValue();
        long to = ((Number) rows.get(rows.size() - 1).get("id")).longValue();
        String name = "audit-%d-%d.ndjson.gz".formatted(from, to);
        String sha = write(props.archivePath().toAbsolutePath(), name, rows);
        jdbc.update("insert into aud_archive_run (from_id, to_id, row_count, file_name, sha256, created_at) values (?, ?, ?, ?, ?, ?)",
                from, to, rows.size(), name, sha, Timestamp.from(clock.instant()));
        log.info("Audit rows {}..{} archived to {} ({} rows)", from, to, name, rows.size());
        return true;
    }

    private String write(Path dir, String name, List<Map<String, Object>> rows) {
        Path target = dir.resolve(name);
        try {
            Files.createDirectories(dir);
            Path tmp = dir.resolve(name + ".part");
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (OutputStream out = new DigestOutputStream(Files.newOutputStream(tmp), digest);
                    BufferedWriter w = new BufferedWriter(new OutputStreamWriter(new GZIPOutputStream(out), StandardCharsets.UTF_8))) {
                for (Map<String, Object> r : rows) {
                    w.write(toJson(r));
                    w.newLine();
                }
            }
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            String hex = HexFormat.of().formatHex(digest.digest());
            Files.writeString(dir.resolve(name + ".sha256"), hex + "  " + name + "\n");
            return hex;
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot write audit archive " + target, e);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** One JSON object per row; old/new values are already JSON text and are embedded as strings so the line stays flat. */
    private static String toJson(Map<String, Object> r) {
        StringBuilder sb = new StringBuilder("{");
        boolean first = true;
        for (Map.Entry<String, Object> e : r.entrySet()) {
            if (!first) {
                sb.append(',');
            }
            first = false;
            Object v = e.getValue();
            sb.append('"').append(e.getKey()).append("\":");
            if (v == null) {
                sb.append("null");
            } else if (v instanceof Number) {
                sb.append(v);
            } else if (v instanceof Timestamp t) {
                sb.append('"').append(t.toInstant()).append('"');
            } else {
                sb.append('"').append(escape(v.toString())).append('"');
            }
        }
        return sb.append('}').toString();
    }

    private static String escape(String s) {
        StringBuilder sb = new StringBuilder(s.length() + 8);
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) {
                        sb.append("\\u%04x".formatted((int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.toString();
    }
}
