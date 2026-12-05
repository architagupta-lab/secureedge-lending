package in.secureedge.lending.platform.integration.client.disabled;

import in.secureedge.lending.platform.integration.api.VoicePort;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** No voice-bot provider configured (production default until the bank chooses one). */
@Component
@ConditionalOnProperty(prefix = "secureedge.integration.voice", name = "mode", havingValue = "none")
class DisabledVoiceAdapter implements VoicePort {

    @Override
    public boolean available() {
        return false;
    }

    @Override
    public String placeCall(String mobile, String scriptCode, int scriptVersion, String language, String scriptText, String referenceId) {
        throw new IllegalStateException("Voice provider is not configured");
    }

    @Override
    public void deleteRecording(String recordingKey) {
        // nothing is recorded without a provider
    }

    @Override
    public boolean verifyCallback(String rawBody, String signatureHeader) {
        return false;
    }
}
