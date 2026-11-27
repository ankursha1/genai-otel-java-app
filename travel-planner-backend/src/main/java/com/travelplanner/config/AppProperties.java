package com.travelplanner.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Application settings. Mirrors {@code backend/app/config.py}; the values come from the same
 * environment variables (see application.yml).
 */
@ConfigurationProperties(prefix = "app")
public record AppProperties(
        String name,
        boolean debug,
        String apiV1Prefix,
        String secretKey,
        String algorithm,
        int accessTokenExpireMinutes,
        int refreshTokenExpireDays,
        String databaseUrl,
        String redisUrl,
        int cacheTtl,
        String corsOrigins,
        boolean useLlm,
        String openaiApiKey,
        String openaiApiBase,
        String modelName,
        double llmTemperature,
        int maxAgentIterations,
        int agentTimeout,
        int wsHeartbeatInterval,
        Telemetry telemetry) {

    /**
     * OpenTelemetry / Instana settings (TRACELOOP_* variable names are kept for compatibility).
     * {@code captureContent} (OTEL_CAPTURE_CONTENT) records prompts, completions and tool arguments/results
     * on the GenAI spans; it is off by default because they can contain user data.
     */
    public record Telemetry(
            boolean enabled,
            String serviceName,
            String environment,
            String baseUrl,
            String headers,
            String instanaHost,
            String resourceAttributes,
            boolean captureContent) {
    }
}
