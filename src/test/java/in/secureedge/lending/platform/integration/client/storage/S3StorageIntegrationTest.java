package in.secureedge.lending.platform.integration.client.storage;

import static org.assertj.core.api.Assertions.assertThat;

import in.secureedge.lending.platform.document.api.DocumentApi;
import in.secureedge.lending.platform.integration.api.DocumentStoragePort;
import in.secureedge.lending.support.PostgresIntegrationTest;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;

/** The whole application with DOCUMENT_STORAGE_MODE=s3: a generated document lands (encrypted) in the bucket and opens. */
@TestPropertySource(properties = {"secureedge.scheduling.enabled=false", "secureedge.integration.storage.mode=s3"})
class S3StorageIntegrationTest extends PostgresIntegrationTest {

    private static final String BUCKET = "secureedge-it";
    private static final GenericContainer<?> S3MOCK = new GenericContainer<>("adobe/s3mock:latest")
            .withExposedPorts(9090)
            .withEnv("COM_ADOBE_TESTING_S3MOCK_STORE_INITIAL_BUCKETS", BUCKET)
            .withEnv("initialBuckets", BUCKET)
            .waitingFor(Wait.forHttp("/" + BUCKET).forPort(9090).forStatusCode(200));

    @DynamicPropertySource
    static void s3(DynamicPropertyRegistry registry) {
        if (!S3MOCK.isRunning()) {
            S3MOCK.start();
        }
        registry.add("secureedge.integration.storage.s3.bucket", () -> BUCKET);
        registry.add("secureedge.integration.storage.s3.endpoint", S3StorageIntegrationTest::endpoint);
        registry.add("secureedge.integration.storage.s3.access-key", () -> "test-key");
        registry.add("secureedge.integration.storage.s3.secret-key", () -> "test-secret");
        registry.add("secureedge.integration.storage.s3.path-style", () -> "true");
    }

    @AfterAll
    static void stop() {
        S3MOCK.stop();
    }

    private static String endpoint() {
        return "http://" + S3MOCK.getHost() + ":" + S3MOCK.getMappedPort(9090);
    }

    @Autowired
    DocumentStoragePort storage;

    @Autowired
    DocumentApi documents;

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void generatedDocumentIsStoredInTheBucket() {
        assertThat(storage).isInstanceOf(S3StorageAdapter.class);

        var dto = documents.storeGeneratedFile("TEST", 4242L, "REPORT", "report.csv", "text/csv",
                "loan,amount\nLN-1,500000\n".getBytes(StandardCharsets.UTF_8));

        String key = jdbc.queryForObject("select storage_key from doc_document where id = ?", String.class, dto.id());
        S3Client raw = S3Client.builder().region(Region.AP_SOUTH_1).endpointOverride(URI.create(endpoint())).forcePathStyle(true)
                .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create("k", "s"))).build();
        byte[] object = raw.getObjectAsBytes(r -> r.bucket(BUCKET).key("documents/" + key)).asByteArray();
        assertThat(new String(object, StandardCharsets.ISO_8859_1)).doesNotContain("LN-1");
        assertThat(new String(documents.open(dto.id()).content(), StandardCharsets.UTF_8)).contains("LN-1,500000");
    }
}
