package in.secureedge.lending.support;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;

/**
 * Base for integration tests on a real PostgreSQL 16 (Blueprint 14.1).
 * Default: Testcontainers (needs Docker). Without Docker, point TEST_DB_URL / TEST_DB_USERNAME /
 * TEST_DB_PASSWORD at an empty throwaway database.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("local")
public abstract class PostgresIntegrationTest {

    private static final String EXTERNAL_URL = System.getenv("TEST_DB_URL");
    private static PostgreSQLContainer<?> container;

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        // Documents go to a throwaway directory; real ClamAV when reachable, else the dev scanner.
        registry.add("secureedge.integration.storage.directory",
                () -> System.getProperty("java.io.tmpdir") + "/lending-test-docs");
        // Decide ONCE: the supplier is evaluated several times during start-up; a lazy check could flip between
        // the two adapters' conditions while clamd is starting and leave no scanner bean at all.
        String antivirus = clamdReachable() ? "clamav" : "none";
        registry.add("secureedge.integration.antivirus.mode", () -> antivirus);
        // each cached test context keeps its own pool: keep them small so the cached contexts fit in max_connections = 100
        registry.add("spring.datasource.hikari.maximum-pool-size", () -> "6");
        registry.add("spring.datasource.hikari.minimum-idle", () -> "1");
        if (EXTERNAL_URL != null) {
            registry.add("spring.datasource.url", () -> EXTERNAL_URL);
            registry.add("spring.datasource.username", () -> System.getenv().getOrDefault("TEST_DB_USERNAME", "lending"));
            registry.add("spring.datasource.password", () -> System.getenv().getOrDefault("TEST_DB_PASSWORD", "lending"));
            return;
        }
        if (container == null) {
            container = new PostgreSQLContainer<>("postgres:16-alpine");
            container.start();
        }
        registry.add("spring.datasource.url", container::getJdbcUrl);
        registry.add("spring.datasource.username", container::getUsername);
        registry.add("spring.datasource.password", container::getPassword);
    }

    protected static boolean clamdReachable() {
        try (java.net.Socket s = new java.net.Socket()) {
            s.connect(new java.net.InetSocketAddress("127.0.0.1", 3310), 300);
            return true;
        } catch (java.io.IOException e) {
            return false;
        }
    }

    /**
     * Dispatches the outbox and waits until no due message is still PENDING. Test contexts with the background
     * poller enabled stay cached while later tests run, and that poller may lock a message (SKIP LOCKED) just
     * before this test's own dispatch - so "dispatchDue() returned" does not mean "the message was processed".
     */
    protected static void drainOutbox(in.secureedge.lending.platform.integration.api.OutboxApi outbox,
            org.springframework.jdbc.core.JdbcTemplate jdbc) throws InterruptedException {
        for (int i = 0; i < 100; i++) {
            outbox.dispatchDue();
            Long due = jdbc.queryForObject(
                    "select count(*) from int_outbox where status = 'PENDING' and next_attempt_at <= now()", Long.class);
            if (due == null || due == 0) {
                return;
            }
            Thread.sleep(100);
        }
        throw new IllegalStateException("outbox not drained within 10 s");
    }
}
