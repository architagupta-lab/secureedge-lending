package in.secureedge.lending.platform.document.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Upload limit; keep in line with spring.servlet.multipart and nginx client_max_body_size. */
@ConfigurationProperties(prefix = "secureedge.documents")
public record DocumentProperties(Long maxSizeBytes) {

    public DocumentProperties {
        maxSizeBytes = maxSizeBytes == null ? 10L * 1024 * 1024 : maxSizeBytes;
    }
}
