package in.secureedge.lending.platform.integration.client.storage;

import in.secureedge.lending.platform.common.util.PiiCrypto;
import in.secureedge.lending.platform.integration.api.DocumentStoragePort;
import in.secureedge.lending.platform.integration.config.StorageProperties;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.checksums.RequestChecksumCalculation;
import software.amazon.awssdk.core.checksums.ResponseChecksumValidation;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3ClientBuilder;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.S3Exception;

/**
 * Stores documents in an S3 bucket (AWS S3 or any S3-compatible store). Active when
 * {@code secureedge.integration.storage.mode=s3}.
 *
 * <ul>
 *   <li>Same protection as the filesystem adapter: every blob is AES-256-GCM encrypted with the PII key <b>before</b>
 *       upload, so the bucket only ever holds ciphertext (a leaked bucket or a wrong ACL exposes nothing). Keep bucket
 *       default encryption and "block public access" on as well.</li>
 *   <li>Same keys: {@code ab/cd/<uuid>.bin} (stored in doc_document), object name = prefix + key. The files of the
 *       filesystem adapter are already in this form, so existing documents move with a plain copy
 *       ({@code aws s3 sync ./data/documents s3://bucket/documents/}); with {@code fallback-to-directory} on, a document
 *       not yet in the bucket is read from the old directory meanwhile.</li>
 *   <li>Write-once: keys are random UUIDs; a blob is deleted only by DPDP erasure after retention. With bucket
 *       versioning on (for backups), set a lifecycle rule that expires old versions after the backup period.</li>
 *   <li>The bucket is checked at start-up: a wrong name, endpoint or key stops the application with a clear message
 *       instead of failing on the first upload.</li>
 * </ul>
 */
@Component
@ConditionalOnProperty(prefix = "secureedge.integration.storage", name = "mode", havingValue = "s3")
class S3StorageAdapter implements DocumentStoragePort {

    private static final Logger log = LoggerFactory.getLogger(S3StorageAdapter.class);

    private final S3Client s3;
    private final String bucket;
    private final String prefix;
    private final Path fallbackRoot;
    private final PiiCrypto crypto;

    @Autowired
    S3StorageAdapter(StorageProperties props, PiiCrypto crypto) {
        this(props, crypto, client(props.s3()));
    }

    S3StorageAdapter(StorageProperties props, PiiCrypto crypto, S3Client s3) {
        StorageProperties.S3 c = props.s3();
        if (c.bucket() == null || c.bucket().isBlank()) {
            throw new IllegalStateException("DOCUMENT_STORAGE_MODE=s3 needs secureedge.integration.storage.s3.bucket (S3_BUCKET)");
        }
        this.s3 = s3;
        this.bucket = c.bucket();
        this.prefix = c.prefix();
        this.crypto = crypto;
        this.fallbackRoot = c.fallbackToDirectory() ? Path.of(props.directory()).toAbsolutePath().normalize() : null;
        try {
            s3.headBucket(b -> b.bucket(bucket));
        } catch (RuntimeException e) {
            throw new IllegalStateException("S3 bucket '" + bucket + "' is not reachable"
                    + (c.endpoint() == null || c.endpoint().isBlank() ? "" : " at " + c.endpoint())
                    + ": check the bucket name, region, endpoint and keys (" + e.getMessage() + ")", e);
        }
        log.info("Documents are stored in S3 bucket {} under '{}'{}", bucket, prefix,
                fallbackRoot == null ? "" : " (reading missing ones from " + fallbackRoot + ")");
    }

    private static S3Client client(StorageProperties.S3 c) {
        S3ClientBuilder b = S3Client.builder()
                .region(Region.of(c.region()))
                .httpClientBuilder(UrlConnectionHttpClient.builder()
                        .connectionTimeout(Duration.ofSeconds(5))
                        .socketTimeout(Duration.ofSeconds(60)))
                // S3-compatible stores do not all understand the newer default checksum headers
                .requestChecksumCalculation(RequestChecksumCalculation.WHEN_REQUIRED)
                .responseChecksumValidation(ResponseChecksumValidation.WHEN_REQUIRED)
                .forcePathStyle(c.pathStyle());
        if (c.endpoint() != null && !c.endpoint().isBlank()) {
            b.endpointOverride(URI.create(c.endpoint()));
        }
        if (c.accessKey() != null && !c.accessKey().isBlank()) {
            b.credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create(c.accessKey(), c.secretKey())));
        } else {
            b.credentialsProvider(DefaultCredentialsProvider.builder().build());
        }
        return b.build();
    }

    @Override
    public String put(byte[] content) {
        String id = UUID.randomUUID().toString();
        String key = id.substring(0, 2) + "/" + id.substring(2, 4) + "/" + id + ".bin";
        try {
            s3.putObject(r -> r.bucket(bucket).key(prefix + key).contentType("application/octet-stream"),
                    RequestBody.fromBytes(crypto.encryptBytes(content)));
            return key;
        } catch (RuntimeException e) {
            log.warn("S3 upload of a document failed: {}", e.toString());
            throw new IllegalStateException("Could not store document", e);
        }
    }

    @Override
    public byte[] get(String storageKey) {
        checkKey(storageKey);
        try {
            return crypto.decryptBytes(s3.getObjectAsBytes(r -> r.bucket(bucket).key(prefix + storageKey)).asByteArray());
        } catch (NoSuchKeyException e) {
            if (fallbackRoot != null) {
                return fromDirectory(storageKey);
            }
            throw new IllegalStateException("Document " + storageKey + " is not in S3 bucket " + bucket, e);
        } catch (S3Exception e) {
            if (e.statusCode() == 404 && fallbackRoot != null) {
                return fromDirectory(storageKey);
            }
            throw new IllegalStateException("Could not read document " + storageKey + " from S3", e);
        }
    }

    @Override
    public void delete(String storageKey) {
        checkKey(storageKey);
        try {
            s3.deleteObject(r -> r.bucket(bucket).key(prefix + storageKey));
            if (fallbackRoot != null) {
                Files.deleteIfExists(fallbackRoot.resolve(storageKey).normalize());
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Could not delete document " + storageKey, e);
        } catch (RuntimeException e) {
            throw new IllegalStateException("Could not delete document " + storageKey + " from S3", e);
        }
    }

    private byte[] fromDirectory(String storageKey) {
        try {
            return crypto.decryptBytes(Files.readAllBytes(fallbackRoot.resolve(storageKey).normalize()));
        } catch (NoSuchFileException e) {
            throw new IllegalStateException("Document " + storageKey + " is neither in S3 bucket " + bucket
                    + " nor in " + fallbackRoot, e);
        } catch (IOException e) {
            throw new UncheckedIOException("Could not read document " + storageKey, e);
        }
    }

    /** Only keys we generated are accepted (no other object of the bucket, no path traversal on the fallback). */
    private static void checkKey(String key) {
        if (key == null || !EncryptedFileSystemStorageAdapter.KEY.matcher(key).matches()) {
            throw new IllegalArgumentException("Invalid storage key");
        }
    }
}
