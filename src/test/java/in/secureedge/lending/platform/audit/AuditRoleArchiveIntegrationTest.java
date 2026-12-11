package in.secureedge.lending.platform.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import in.secureedge.lending.platform.audit.api.AuditApi;
import in.secureedge.lending.platform.audit.config.AuditRetentionProperties;
import in.secureedge.lending.platform.audit.service.AuditArchiveService;
import in.secureedge.lending.platform.common.security.CurrentUser;
import in.secureedge.lending.support.PostgresIntegrationTest;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.support.TransactionTemplate;

/** Task 44: every audit row carries the acting user's role, and old rows are archived to checksummed files. */
@TestPropertySource(properties = {"secureedge.audit.retention.archive-dir=target/test-audit-archive",
        "secureedge.audit.retention.batch-size=2", "secureedge.audit.retention.archive-after-months=24"})
class AuditRoleArchiveIntegrationTest extends PostgresIntegrationTest {

    @Autowired AuditApi audit;
    @Autowired AuditArchiveService archive;
    @Autowired JdbcTemplate jdbc;
    @Autowired TransactionTemplate tx;

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void roleIsStoredOnEveryRecord() {
        signIn(7L, "role.tester", List.of("CREDIT_ANALYST", "BRANCH_OFFICER"));
        audit.recordSecurityEvent("ROLE_TEST", 1L, "WITH_USER", Map.of("k", "v"));
        tx.executeWithoutResult(s -> audit.record("ROLE_TEST", 2L, "IN_TX", null, Map.of("k", "v")));
        SecurityContextHolder.clearContext();
        audit.recordSecurityEvent("ROLE_TEST", 3L, "NO_USER", null);

        assertThat(role(1L)).as("roles are sorted and comma separated").isEqualTo("BRANCH_OFFICER,CREDIT_ANALYST");
        assertThat(role(2L)).isEqualTo("BRANCH_OFFICER,CREDIT_ANALYST");
        assertThat(role(3L)).as("a job or unauthenticated event is SYSTEM").isEqualTo("SYSTEM");
        signIn(8L, "no.roles", List.of());
        audit.recordSecurityEvent("ROLE_TEST", 4L, "EMPTY", null);
        assertThat(role(4L)).as("a signed-in user without a role is never blank").isEqualTo("UNKNOWN");
        assertThatThrownBy(() -> jdbc.update("update aud_audit_log set role = null where entity_type = 'ROLE_TEST'"))
                .as("the column is mandatory").isNotNull();
    }

    @Test
    void oldRowsAreArchivedOnceWithAChecksumAndRecentRowsStay() throws Exception {
        long a = insertAudit("ARCH_TEST", 1L, 3);
        long b = insertAudit("ARCH_TEST", 2L, 3);
        long c = insertAudit("ARCH_TEST", 3L, 3);
        long recent = insertAudit("ARCH_TEST", 4L, 0);

        assertThat(archive.archiveDue()).as("3 old rows, batch size 2: two files").isEqualTo(2);
        List<Map<String, Object>> runs = jdbc.queryForList("select * from aud_archive_run where to_id >= ? order by id", a);
        assertThat(runs).hasSize(2);
        assertThat(runs.stream().mapToLong(r -> ((Number) r.get("to_id")).longValue()).max().getAsLong()).isEqualTo(c);
        assertThat(runs.stream().mapToLong(r -> ((Number) r.get("to_id")).longValue()).max().getAsLong()).isLessThan(recent);

        long lines = 0;
        for (Map<String, Object> run : runs) {
            Path file = Path.of("target/test-audit-archive", (String) run.get("file_name"));
            byte[] raw = Files.readAllBytes(file);
            assertThat(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw))).isEqualTo(run.get("sha256"));
            assertThat(Files.readString(Path.of(file + ".sha256"))).startsWith((String) run.get("sha256"));
            try (InputStream in = new GZIPInputStream(Files.newInputStream(file))) {
                String text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                assertThat(text).contains("\"entity_type\":\"ARCH_TEST\"").contains("\"role\":\"SYSTEM\"").doesNotContain("\"id\":" + recent + ",");
                lines += text.lines().count();
            }
        }
        assertThat(lines).isEqualTo(3L);
        assertThat(b).isBetween(a, c);

        assertThat(archive.archiveDue()).as("nothing new: no second copy").isZero();
        assertThat(jdbc.queryForObject("select count(*) from aud_audit_log where id in (?, ?, ?, ?)", Long.class, a, b, c, recent))
                .as("the live table keeps every row").isEqualTo(4L);
    }

    @Test
    void retentionBelowEightYearsIsRefused() {
        assertThatThrownBy(() -> new AuditRetentionProperties(7, 24, null, null)).hasMessageContaining("at least 8");
        assertThatThrownBy(() -> new AuditRetentionProperties(8, 96, null, null)).hasMessageContaining("archive-after-months");
        assertThat(new AuditRetentionProperties(null, null, null, null).years()).isEqualTo(10);
    }

    private long insertAudit(String type, long entityId, int yearsAgo) {
        Long id = jdbc.queryForObject("select nextval('aud_audit_log_seq')", Long.class);
        jdbc.update("insert into aud_audit_log (id, entity_type, entity_id, action, username, role, at) "
                + "values (?, ?, ?, 'TEST', 'SYSTEM', 'SYSTEM', ?)", id, type, entityId,
                java.sql.Timestamp.from(Instant.now().minus(java.time.Duration.ofDays(365L * yearsAgo))));
        return id;
    }

    private String role(long entityId) {
        return jdbc.queryForObject("select role from aud_audit_log where entity_type = 'ROLE_TEST' and entity_id = ? order by id desc limit 1",
                String.class, entityId);
    }

    private static void signIn(long uid, String username, List<String> roles) {
        Jwt jwt = Jwt.withTokenValue("t").header("alg", "none").subject(username).claim(CurrentUser.CLAIM_USER_ID, uid)
                .claim(CurrentUser.CLAIM_ROLES, roles).claim(CurrentUser.CLAIM_PERMISSIONS, List.of()).build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));
    }
}
