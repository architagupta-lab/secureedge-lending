package in.secureedge.lending.platform.integration.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Where encrypted document blobs are kept.
 *
 * @param mode      {@code filesystem} (default) = {@link #directory}; {@code s3} = an S3 bucket (AWS S3 or any
 *                  S3-compatible store: MinIO, SeaweedFS, Ceph, the bank's object storage)
 * @param directory filesystem mode: where blobs are written (a Docker volume in production). In s3 mode it is only read,
 *                  for documents not yet copied to the bucket, when {@code s3.fallbackToDirectory} is on.
 * @param s3        bucket settings, used when mode = s3
 */
@ConfigurationProperties(prefix = "secureedge.integration.storage")
public record StorageProperties(String mode, String directory, S3 s3) {

    public StorageProperties {
        mode = mode == null || mode.isBlank() ? "filesystem" : mode;
        directory = directory == null || directory.isBlank() ? "./data/documents" : directory;
        s3 = s3 == null ? new S3(null, null, null, null, null, null, null, null) : s3;
    }

    /** Filesystem only (tests, tools). */
    public static StorageProperties filesystem(String directory) {
        return new StorageProperties("filesystem", directory, null);
    }

    /**
     * @param bucket              bucket name (must exist; the app does not create it)
     * @param region              e.g. ap-south-1 (Mumbai); any value for S3-compatible stores
     * @param endpoint            empty for AWS; the store's URL for S3-compatible ones (e.g. http://minio:9000)
     * @param accessKey           empty = default AWS credentials (IAM role on EC2/ECS, env, profile)
     * @param secretKey           secret of {@code accessKey}; never committed
     * @param prefix              key prefix inside the bucket, e.g. {@code documents/}
     * @param pathStyle           true for most S3-compatible stores (http://host/bucket/key); false for AWS
     * @param fallbackToDirectory read a document from {@code directory} when it is not in the bucket (during the copy
     *                            of existing documents to S3); new documents always go to the bucket
     */
    public record S3(String bucket, String region, String endpoint, String accessKey, String secretKey, String prefix,
            Boolean pathStyle, Boolean fallbackToDirectory) {

        public S3 {
            region = region == null || region.isBlank() ? "ap-south-1" : region;
            prefix = prefix == null ? "documents/" : prefix;
            pathStyle = pathStyle != null && pathStyle;
            fallbackToDirectory = fallbackToDirectory != null && fallbackToDirectory;
        }
    }
}
