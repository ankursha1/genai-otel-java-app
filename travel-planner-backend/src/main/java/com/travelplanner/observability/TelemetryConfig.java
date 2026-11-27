package com.travelplanner.observability;

import com.travelplanner.config.AppProperties;
import com.travelplanner.config.ConfigParsers;
import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.common.AttributesBuilder;
import io.opentelemetry.api.metrics.Meter;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.api.trace.propagation.W3CTraceContextPropagator;
import io.opentelemetry.context.propagation.ContextPropagators;
import io.opentelemetry.exporter.otlp.http.metrics.OtlpHttpMetricExporter;
import io.opentelemetry.exporter.otlp.http.metrics.OtlpHttpMetricExporterBuilder;
import io.opentelemetry.exporter.otlp.http.trace.OtlpHttpSpanExporter;
import io.opentelemetry.exporter.otlp.http.trace.OtlpHttpSpanExporterBuilder;
import io.opentelemetry.sdk.OpenTelemetrySdk;
import io.opentelemetry.sdk.metrics.SdkMeterProvider;
import io.opentelemetry.sdk.metrics.SdkMeterProviderBuilder;
import io.opentelemetry.sdk.metrics.export.PeriodicMetricReader;
import io.opentelemetry.sdk.resources.Resource;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.SdkTracerProviderBuilder;
import io.opentelemetry.sdk.trace.export.BatchSpanProcessor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;
import java.util.Map;

/**
 * OpenTelemetry SDK bootstrap. Replaces {@code Traceloop.init(...)} from the Python backend: OTLP/HTTP
 * (protobuf) export of traces and metrics to Instana, with the {@code INSTANA_PLUGIN=genai} resource attribute.
 * The metrics (token usage, operation duration) feed Instana's GenAI dashboard.
 */
@Configuration
public class TelemetryConfig {

    private static final Logger log = LoggerFactory.getLogger(TelemetryConfig.class);

    /** Instrumentation scope for business spans (custom spans, GenAI spans). */
    public static final String TRACER_NAME = "travel_planner";

    private static final String TRACES_PATH = "/v1/traces";
    private static final String METRICS_PATH = "/v1/metrics";

    @Bean(destroyMethod = "close")
    public OpenTelemetrySdk openTelemetry(AppProperties properties) {
        AppProperties.Telemetry config = properties.telemetry();
        Resource resource = buildResource(config);
        SdkTracerProviderBuilder tracerProvider = SdkTracerProvider.builder().setResource(resource);
        SdkMeterProviderBuilder meterProvider = SdkMeterProvider.builder().setResource(resource);

        if (config.enabled() && config.baseUrl() != null && !config.baseUrl().isBlank()) {
            String endpoint = tracesEndpoint(config.baseUrl());
            OtlpHttpSpanExporterBuilder exporter = OtlpHttpSpanExporter.builder()
                    .setEndpoint(endpoint)
                    .setTimeout(Duration.ofSeconds(10));
            buildHeaders(config).forEach(exporter::addHeader);
            tracerProvider.addSpanProcessor(BatchSpanProcessor.builder(exporter.build()).build());
            log.info("OpenTelemetry tracing enabled: service={}, endpoint={}", config.serviceName(), endpoint);

            String metricsEndpoint = metricsEndpoint(config.baseUrl());
            OtlpHttpMetricExporterBuilder metricExporter = OtlpHttpMetricExporter.builder()
                    .setEndpoint(metricsEndpoint)
                    .setTimeout(Duration.ofSeconds(10));
            buildHeaders(config).forEach(metricExporter::addHeader);
            meterProvider.registerMetricReader(PeriodicMetricReader.builder(metricExporter.build())
                    .setInterval(Duration.ofSeconds(30))
                    .build());
            log.info("OpenTelemetry metrics enabled: endpoint={}", metricsEndpoint);
        } else {
            log.info("OpenTelemetry export disabled (OTEL_ENABLED=false or no TRACELOOP_BASE_URL)");
        }

        return OpenTelemetrySdk.builder()
                .setTracerProvider(tracerProvider.build())
                .setMeterProvider(meterProvider.build())
                .setPropagators(ContextPropagators.create(W3CTraceContextPropagator.getInstance()))
                .build();
    }

    @Bean
    public Tracer tracer(OpenTelemetry openTelemetry) {
        return openTelemetry.getTracer(TRACER_NAME);
    }

    @Bean
    public Meter meter(OpenTelemetry openTelemetry) {
        return openTelemetry.getMeter(TRACER_NAME);
    }

    /** Appends {@code /v1/traces} to the OTLP base URL unless it is already there. */
    static String tracesEndpoint(String baseUrl) {
        String url = baseUrl.trim();
        while (url.endsWith("/")) {
            url = url.substring(0, url.length() - 1);
        }
        return url.endsWith(TRACES_PATH) ? url : url + TRACES_PATH;
    }

    /** The metrics endpoint for the same OTLP base URL (a base URL that already ends in /v1/traces is accepted). */
    static String metricsEndpoint(String baseUrl) {
        String url = baseUrl.trim();
        while (url.endsWith("/")) {
            url = url.substring(0, url.length() - 1);
        }
        if (url.endsWith(METRICS_PATH)) {
            return url;
        }
        if (url.endsWith(TRACES_PATH)) {
            url = url.substring(0, url.length() - TRACES_PATH.length());
        }
        return url + METRICS_PATH;
    }

    /** TRACELOOP_HEADERS entries plus {@code x-instana-host} (as the Python backend sends both). */
    static Map<String, String> buildHeaders(AppProperties.Telemetry config) {
        Map<String, String> headers = ConfigParsers.parseKeyValues(config.headers());
        if (config.instanaHost() != null && !config.instanaHost().isBlank()) {
            headers.putIfAbsent("x-instana-host", config.instanaHost());
        }
        return headers;
    }

    static Resource buildResource(AppProperties.Telemetry config) {
        AttributesBuilder attributes = Attributes.builder()
                .put(AttributeKey.stringKey("service.name"), config.serviceName());
        if (config.environment() != null && !config.environment().isBlank()) {
            attributes.put(AttributeKey.stringKey("deployment.environment.name"), config.environment());
        }
        ConfigParsers.parseKeyValues(config.resourceAttributes())
                .forEach((key, value) -> attributes.put(AttributeKey.stringKey(key), value));
        return Resource.getDefault().merge(Resource.create(attributes.build()));
    }
}
