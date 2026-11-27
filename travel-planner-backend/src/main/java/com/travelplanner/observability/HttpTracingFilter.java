package com.travelplanner.observability;

import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.context.Context;
import io.opentelemetry.context.Scope;
import io.opentelemetry.context.propagation.TextMapGetter;
import io.opentelemetry.context.propagation.TextMapPropagator;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerMapping;

import java.io.IOException;
import java.util.Collections;

/**
 * Creates a SERVER entry span per HTTP request so Instana can build a stable service entity. Equivalent
 * of the Python {@code tracing_middleware}: CORS preflight (OPTIONS) and WebSocket upgrades are passed
 * through without a span.
 */
@Component
public class HttpTracingFilter extends OncePerRequestFilter {

    static final String TRACER_NAME = "travel_planner.http";

    private static final AttributeKey<String> HTTP_METHOD = AttributeKey.stringKey("http.request.method");
    private static final AttributeKey<String> URL_PATH = AttributeKey.stringKey("url.path");
    private static final AttributeKey<String> URL_SCHEME = AttributeKey.stringKey("url.scheme");
    private static final AttributeKey<String> SERVER_ADDRESS = AttributeKey.stringKey("server.address");
    private static final AttributeKey<String> CLIENT_ADDRESS = AttributeKey.stringKey("client.address");
    private static final AttributeKey<String> HTTP_ROUTE = AttributeKey.stringKey("http.route");
    private static final AttributeKey<Long> HTTP_STATUS = AttributeKey.longKey("http.response.status_code");
    private static final AttributeKey<Double> DURATION_MS = AttributeKey.doubleKey("http.server_duration_ms");

    private static final TextMapGetter<HttpServletRequest> HEADER_GETTER = new TextMapGetter<>() {
        @Override
        public Iterable<String> keys(HttpServletRequest request) {
            return Collections.list(request.getHeaderNames());
        }

        @Override
        public String get(HttpServletRequest request, String key) {
            return request == null ? null : request.getHeader(key);
        }
    };

    private final Tracer tracer;
    private final TextMapPropagator propagator;

    public HttpTracingFilter(OpenTelemetry openTelemetry) {
        this.tracer = openTelemetry.getTracer(TRACER_NAME);
        this.propagator = openTelemetry.getPropagators().getTextMapPropagator();
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return "OPTIONS".equalsIgnoreCase(request.getMethod())
                || "websocket".equalsIgnoreCase(request.getHeader("Upgrade"));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String path = request.getRequestURI();
        long startNanos = System.nanoTime();
        Context parent = propagator.extract(Context.current(), request, HEADER_GETTER);

        Span span = tracer.spanBuilder(request.getMethod() + " " + path)
                .setSpanKind(SpanKind.SERVER)
                .setParent(parent)
                .startSpan();
        span.setAttribute(HTTP_METHOD, request.getMethod());
        span.setAttribute(URL_PATH, path);
        span.setAttribute(URL_SCHEME, request.getScheme());
        span.setAttribute(SERVER_ADDRESS, request.getServerName() != null ? request.getServerName() : "localhost");
        if (request.getRemoteAddr() != null) {
            span.setAttribute(CLIENT_ADDRESS, request.getRemoteAddr());
        }

        try (Scope ignored = span.makeCurrent()) {
            chain.doFilter(request, response);
        } catch (IOException | ServletException | RuntimeException e) {
            span.recordException(e);
            span.setStatus(StatusCode.ERROR, String.valueOf(e.getMessage()));
            throw e;
        } finally {
            Object route = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
            if (route != null) {
                span.setAttribute(HTTP_ROUTE, route.toString());
            }
            int status = response.getStatus();
            span.setAttribute(HTTP_STATUS, (long) status);
            span.setAttribute(DURATION_MS, Math.round((System.nanoTime() - startNanos) / 10_000.0) / 100.0);
            if (status >= 500) {
                span.setStatus(StatusCode.ERROR);
            }
            span.end();
        }
    }
}
