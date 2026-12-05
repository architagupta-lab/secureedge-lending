package in.secureedge.lending.platform.integration.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** @param directory where encrypted document blobs are written (a Docker volume in production). */
@ConfigurationProperties(prefix = "secureedge.integration.storage")
public record StorageProperties(String directory) {

    public StorageProperties {
        directory = directory == null || directory.isBlank() ? "./data/documents" : directory;
    }
}
