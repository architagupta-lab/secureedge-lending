package in.secureedge.lending.platform.document.model;

import java.util.Optional;

/**
 * Detects the real file type from its first bytes (magic numbers), never from the name or the
 * browser-supplied content type (Blueprint 12.1: type whitelist PDF/JPG/PNG).
 */
public final class FileTypeDetector {

    public record FileType(String contentType, String extension) {
    }

    private FileTypeDetector() {
    }

    public static Optional<FileType> detect(byte[] b) {
        if (b == null || b.length < 4) {
            return Optional.empty();
        }
        if (b[0] == '%' && b[1] == 'P' && b[2] == 'D' && b[3] == 'F') {
            return Optional.of(new FileType("application/pdf", "pdf"));
        }
        if ((b[0] & 0xFF) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G') {
            return Optional.of(new FileType("image/png", "png"));
        }
        if ((b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xD8 && (b[2] & 0xFF) == 0xFF) {
            return Optional.of(new FileType("image/jpeg", "jpg"));
        }
        return Optional.empty();
    }
}
