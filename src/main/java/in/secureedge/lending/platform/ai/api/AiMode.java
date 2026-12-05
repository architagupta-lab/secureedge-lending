package in.secureedge.lending.platform.ai.api;

/** Blueprint 16.1 modes. */
public enum AiMode {
    /** Not called; normal manual / rule-based flow. Default for every feature. */
    OFF,
    /** Runs in the background, result logged only; users see nothing. */
    SHADOW,
    /** Result shown with confidence and reasons; a human accepts, edits or rejects. */
    ASSIST,
    /** Acts on its own when confidence >= threshold; below it, falls back to a human. */
    AUTO
}
