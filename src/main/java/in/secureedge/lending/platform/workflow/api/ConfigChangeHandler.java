package in.secureedge.lending.platform.workflow.api;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Implemented by the module that owns a configuration table (product charges, document checklist, scorecards,
 * delegation matrix). The workflow module keeps the maker-checker request; the owner validates and applies it.
 */
public interface ConfigChangeHandler {

    /** The {@code config_type} this handler owns, e.g. PRODUCT_CHARGE. */
    String configType();

    /**
     * Throws a BusinessException when the change is not allowed. Called when the change is requested and again just
     * before it is applied, because the configuration may have changed in between.
     */
    void validate(ConfigChangeAction action, String configKey, JsonNode payload);

    /** Writes the approved change and its audit record. Runs inside the approval transaction. */
    void apply(ConfigChangeAction action, String configKey, JsonNode payload);
}
