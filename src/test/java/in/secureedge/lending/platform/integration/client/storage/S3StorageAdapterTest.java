package in.secureedge.lending.platform.integration.client.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import in.secureedge.lending.platform.common.config.CryptoProperties;
import in.secureedge.lending.platform.common.util.PiiCrypto;
import in.secureedge.lending.platform.integration.config.StorageProperties;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;

/**
 * Against a real S3-compatible server (Adobe S3Mock in Docker): round trip, ciphertext-only bucket, key checks,
 * the read fallback for documents not yet copied, and the start-up check.
 */
class S3StorageAdapterTest {

    private static final String BUCKET = "secureedge-docs";
    private static GenericContainer<?> s3mock;

    private final PiiCrypto crypto = new PiiCrypto(new CryptoProperties(
            "ZGV2LW9ubHktcGlpLWtleS0zMi1ieXRlcy1sb25nISE=", "ZGV2LW9ubHktaGFzaC1rZXktMzItYnl0ZXMtbG9uZyE="));

    @TempDir
    Path dir;

    @BeforeAll
    static void start() {
        s3mock = new GenericContainer<>("adobe/s3mock:latest")
                .withExposedPorts(9090)
                .withEnv("COM_ADOBE_TESTING_S3MOCK_STORE_INITIAL_BUCKETS", BUCKET)
                .withEnv("initialBuckets", BUCKET)
                .waitingFor(Wait.forHttp("/" + BUCKET).forPort(9090).forStatusCode(200));
        s3mock.start();
    }

    @AfterAll
    static void stop() {
        s3mock.stop();
    }

    private static String endpoint() {
        return "http://" + s3mock.getHost() + ":" + s3mock.getMappedPort(9090);
    }

    private StorageProperties props(String bucket, boolean fallback) {
        return new StorageProperties("s3", dir.toString(), new StorageProperties.S3(bucket, "ap-south-1", endpoint(),
                "test-key", "test-secret", "documents/", true, fallback));
    }

    private S3StorageAdapter adapter(boolean fallback) {
        return new S3StorageAdapter(props(BUCKET, fallback), crypto);
    }

    private static S3Client raw() {
        return S3Client.builder().region(Region.AP_SOUTH_1).endpointOverride(java.net.URI.create(endpoint()))
                .forcePathStyle(true)
                .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create("k", "s"))).build();
    }

    @Test
    void storesEncryptedAndReadsBack() {
        S3StorageAdapter s3 = adapter(false);
        byte[] pdf = "%PDF-1.7 KFS for Asha Verma PAN ABCDE1234F".getBytes(StandardCharsets.UTF_8);

        String key = s3.put(pdf);

        assertThat(key).matches("^[0-9a-f]{2}/[0-9a-f]{2}/[0-9a-f-]{36}\\.bin$");
        assertThat(s3.get(key)).isEqualTo(pdf);
        byte[] stored = raw().getObjectAsBytes(r -> r.bucket(BUCKET).key("documents/" + key)).asByteArray();
        assertThat(new String(stored, StandardCharsets.ISO_8859_1)).doesNotContain("Asha Verma").doesNotContain("ABCDE1234F");
        assertThat(s3.put(pdf)).isNotEqualTo(key);
    }

    @Test
    void onlyOwnKeysAreRead() {
        S3StorageAdapter s3 = adapter(true);
        assertThatThrownBy(() -> s3.get("../../etc/passwd")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> s3.get("other/object.txt")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void documentsNotYetCopiedAreReadFromTheOldDirectory() throws Exception {
        // a file written by the filesystem adapter before the switch to S3
        EncryptedFileSystemStorageAdapter fs = new EncryptedFileSystemStorageAdapter(StorageProperties.filesystem(dir.toString()), crypto);
        byte[] old = "old sanction letter".getBytes(StandardCharsets.UTF_8);
        String oldKey = fs.put(old);

        assertThat(adapter(true).get(oldKey)).isEqualTo(old);
        assertThatThrownBy(() -> adapter(false).get(oldKey)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("not in S3 bucket");

        // copied as-is (aws s3 sync): same key, same encrypted bytes, now served from the bucket
        byte[] file = Files.readAllBytes(dir.resolve(oldKey));
        raw().putObject(r -> r.bucket(BUCKET).key("documents/" + oldKey),
                software.amazon.awssdk.core.sync.RequestBody.fromBytes(file));
        Files.delete(dir.resolve(oldKey));
        assertThat(adapter(false).get(oldKey)).isEqualTo(old);
    }

    @Test
    void missingDocumentEverywhereIsAClearError() {
        assertThatThrownBy(() -> adapter(true).get("aa/bb/aabbcccc-0000-4000-8000-000000000000.bin"))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("neither in S3 bucket");
    }

    @Test
    void wrongBucketStopsStartUp() {
        assertThatThrownBy(() -> new S3StorageAdapter(props("no-such-bucket", false), crypto))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("no-such-bucket")
                .hasMessageContaining("not reachable");
        assertThatThrownBy(() -> new S3StorageAdapter(props(" ", false), crypto))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("S3_BUCKET");
    }
}
