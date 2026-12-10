package in.secureedge.lending.platform.integration.client.storage;

import in.secureedge.lending.platform.integration.config.StorageProperties;

import in.secureedge.lending.platform.common.util.PiiCrypto;
import in.secureedge.lending.platform.integration.api.DocumentStoragePort;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Stores each document AES-256-GCM encrypted (PII key) under a random key: {dir}/ab/cd/<uuid>.bin.
 * Tampering is detected on read (GCM tag). Files are write-once; they are deleted only by DPDP erasure after retention.
 * Back the directory up together with the database (deploy/scripts/backup-db.sh does both).
 * Active when {@code secureedge.integration.storage.mode=filesystem} (the default); see {@link S3StorageAdapter} for s3.
 */
@Component
@ConditionalOnProperty(prefix = "secureedge.integration.storage", name = "mode", havingValue = "filesystem", matchIfMissing = true)
class EncryptedFileSystemStorageAdapter implements DocumentStoragePort {

    static final Pattern KEY = Pattern.compile("^[0-9a-f]{2}/[0-9a-f]{2}/[0-9a-f-]{36}\\.bin$");

    private final Path root;
    private final PiiCrypto crypto;

    EncryptedFileSystemStorageAdapter(StorageProperties props, PiiCrypto crypto) {
        this.root = Path.of(props.directory()).toAbsolutePath().normalize();
        this.crypto = crypto;
        try {
            Files.createDirectories(root);
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot create document directory " + root, e);
        }
    }

    @Override
    public String put(byte[] content) {
        String id = UUID.randomUUID().toString();
        String key = id.substring(0, 2) + "/" + id.substring(2, 4) + "/" + id + ".bin";
        Path file = resolve(key);
        try {
            Files.createDirectories(file.getParent());
            Files.write(file, crypto.encryptBytes(content), StandardOpenOption.CREATE_NEW);
            return key;
        } catch (IOException e) {
            throw new UncheckedIOException("Could not store document", e);
        }
    }

    @Override
    public byte[] get(String storageKey) {
        try {
            return crypto.decryptBytes(Files.readAllBytes(resolve(storageKey)));
        } catch (IOException e) {
            throw new UncheckedIOException("Could not read document " + storageKey, e);
        }
    }

    @Override
    public void delete(String storageKey) {
        try {
            Files.deleteIfExists(resolve(storageKey));
        } catch (IOException e) {
            throw new UncheckedIOException("Could not delete document " + storageKey, e);
        }
    }

    /** Only keys we generated are accepted: no path traversal possible. */
    private Path resolve(String key) {
        if (!KEY.matcher(key).matches()) {
            throw new IllegalArgumentException("Invalid storage key");
        }
        return root.resolve(key).normalize();
    }
}
