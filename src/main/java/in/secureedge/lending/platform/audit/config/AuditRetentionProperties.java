package in.secureedge.lending.platform.audit.config;

import java.nio.file.Path;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Audit retention (Blueprint 12.2, task 44). {@code years}: how long audit rows must be kept (the bank's policy is 8 to 10 years;
 * values below 8 are refused at start-up). {@code archiveAfterMonths}: rows older than this are exported to compressed files by
 * the archive job. The live table is never purged by the application: its database user has no DELETE on it, so removing rows
 * older than {@code years} is a DBA step (deploy/db/audit-purge.sql) and only for rows that are already archived.
 */
@ConfigurationProperties(prefix = "secureedge.audit.retention")
public record AuditRetentionProperties(Integer years, Integer archiveAfterMonths, String archiveDir, Integer batchSize) {

    public static final int MIN_YEARS = 8;

    public AuditRetentionProperties {
        years = years == null ? 10 : years;
        archiveAfterMonths = archiveAfterMonths == null ? 24 : archiveAfterMonths;
        archiveDir = archiveDir == null || archiveDir.isBlank() ? "./data/audit-archive" : archiveDir.trim();
        batchSize = batchSize == null ? 50_000 : batchSize;
        if (years < MIN_YEARS) {
            throw new IllegalStateException("secureedge.audit.retention.years must be at least " + MIN_YEARS + " (bank retention policy)");
        }
        if (archiveAfterMonths < 1 || archiveAfterMonths >= years * 12) {
            throw new IllegalStateException("secureedge.audit.retention.archive-after-months must be between 1 and the retention period");
        }
        if (batchSize < 1) {
            throw new IllegalStateException("secureedge.audit.retention.batch-size must be positive");
        }
    }

    public Path archivePath() {
        return Path.of(archiveDir);
    }
}
