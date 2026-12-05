package in.secureedge.lending.platform.ai.provider;

import com.fasterxml.jackson.databind.JsonNode;
import in.secureedge.lending.platform.ai.api.AiFeature;
import java.math.BigDecimal;
import java.util.List;

/**
 * Adapter to an AI capability (LLM, OCR, face, speech, ML scoring service, or built-in rules). {@code external()}
 * providers only ever receive masked input (Blueprint 16.5 / 16.8).
 */
public interface AiProvider {

    String code();

    boolean external();

    boolean supports(AiFeature feature);

    Output invoke(AiFeature feature, String promptVersion, JsonNode input);

    record Output(JsonNode value, BigDecimal confidence, List<String> reasons, BigDecimal cost, String modelVersion) {
    }
}
