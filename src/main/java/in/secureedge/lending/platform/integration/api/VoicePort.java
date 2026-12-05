package in.secureedge.lending.platform.integration.api;

/**
 * Voice / AI calling-agent provider (Blueprint 16.4: voice bot). The provider dials, speaks the approved script
 * (which starts with the automated-call disclosure), records the call and posts the outcome to our webhook.
 */
public interface VoicePort {

    /** @return provider call id */
    String placeCall(String mobile, String scriptCode, int scriptVersion, String language, String scriptText, String referenceId);

    /** False when no provider is configured for this channel (mode "none"): journeys skip it or use the fallback. */
    default boolean available() {
        return true;
    }

    /** Deletes a recording at the end of its retention period. */
    void deleteRecording(String recordingKey);

    boolean verifyCallback(String rawBody, String signatureHeader);
}
