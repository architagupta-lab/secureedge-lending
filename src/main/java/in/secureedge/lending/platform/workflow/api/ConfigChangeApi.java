package in.secureedge.lending.platform.workflow.api;

import com.fasterxml.jackson.databind.JsonNode;
import in.secureedge.lending.platform.common.security.UserContext;

/** Maker side of configuration maker-checker. The checker uses /api/v1/admin/config-changes. */
public interface ConfigChangeApi {

    /**
     * Validates the change with its handler and records it as PENDING; nothing is written to the configuration yet.
     * Throws CFG-102 when the same item already has a pending change.
     */
    ConfigChangeDto request(String configType, String configKey, ConfigChangeAction action, JsonNode payload, String reason,
            UserContext maker);
}
