package in.secureedge.lending.platform.integration.client.voice;

import in.secureedge.lending.platform.integration.api.VoicePort;
import in.secureedge.lending.platform.integration.service.ApiCallLogger;
import in.secureedge.lending.platform.integration.client.HmacSigner;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Development voice-bot provider: "places" the call and remembers the script spoken; the outcome is posted to the
 * webhook by the test / dev tools (a real provider calls back when the call ends).
 */
@Component
@ConditionalOnProperty(prefix = "secureedge.integration.voice", name = "mode", havingValue = "mock", matchIfMissing = true)
public class MockVoiceAdapter implements VoicePort {

    private final Map<String, String> lastScript = new ConcurrentHashMap<>();
    private final Map<String, String> callIds = new ConcurrentHashMap<>();
    private final Set<String> deleted = ConcurrentHashMap.newKeySet();
    private final HmacSigner signer;
    private final ApiCallLogger log;

    MockVoiceAdapter(@Value("${secureedge.integration.voice.callback-secret:dev-voice-callback-secret}") String secret,
            ApiCallLogger log) {
        this.signer = new HmacSigner(secret);
        this.log = log;
    }

    @Override
    public String placeCall(String mobile, String scriptCode, int scriptVersion, String language, String scriptText,
            String referenceId) {
        String id = "MOCKCALL-" + UUID.randomUUID().toString().substring(0, 12);
        lastScript.put(mobile, scriptText);
        callIds.put(mobile, id);
        log.log("VOICE_MOCK", "placeCall", referenceId, 1, "{\"script\":\"" + scriptCode + "/v" + scriptVersion + "\"}",
                "{\"id\":\"" + id + "\"}", 200, "PLACED", null, 8);
        return id;
    }

    @Override
    public void deleteRecording(String recordingKey) {
        deleted.add(recordingKey);
    }

    @Override
    public boolean verifyCallback(String rawBody, String signatureHeader) {
        return signer.verify(rawBody, signatureHeader);
    }

    public String sign(String rawBody) {
        return signer.sign(rawBody);
    }

    public String lastScript(String mobile) {
        return lastScript.get(mobile);
    }

    public String lastCallId(String mobile) {
        return callIds.get(mobile);
    }

    public boolean recordingDeleted(String key) {
        return deleted.contains(key);
    }
}
