package in.secureedge.lending.platform.ai.api;

/** Single entry point for every AI feature (Blueprint 16.6). Never throws for AI problems - returns a fallback result. */
public interface AiGateway {

    <T> AiResult<T> run(AiFeature feature, AiContext ctx, Object input, Class<T> outputType);

    /** Effective mode for a scope (for UIs that show or hide AI panels). */
    AiMode modeFor(AiFeature feature, AiContext ctx);
}
