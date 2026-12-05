package in.secureedge.lending.platform.integration.api;

/** Antivirus scan of uploaded content before it is stored (Blueprint 12.1: ClamAV). */
public interface VirusScanPort {

    ScanResult scan(byte[] content, String referenceId);

    /**
     * @param clean     true only when the engine positively reported no threat
     * @param signature threat name when infected
     * @param engine    e.g. "clamav", "none"
     * @param error     set when the scanner could not be reached; callers must treat as NOT clean
     */
    record ScanResult(boolean clean, String signature, String engine, String error) {
    }
}
