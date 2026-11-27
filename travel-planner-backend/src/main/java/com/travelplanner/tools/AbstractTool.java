package com.travelplanner.tools;

import com.travelplanner.observability.GenAiTelemetry;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.context.Scope;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Template for tools: validates parameters, simulates the network latency of the real API the mock stands
 * in for, then calls {@link #doExecute(Map)}. {@link #execute(Map)} is the single entry point that
 * telemetry wraps in a {@code <name>.tool} span.
 */
public abstract class AbstractTool implements Tool {

    private final Logger log = LoggerFactory.getLogger(getClass());

    private final String name;
    private final String description;
    private final List<String> requiredParams;
    private final long simulatedLatencyMillis;
    /** Records the {@code <name>.tool} span. Records nothing until Spring (or a test) sets a real one. */
    private GenAiTelemetry telemetry = GenAiTelemetry.noop();

    protected AbstractTool(String name, String description, List<String> requiredParams, long simulatedLatencyMillis) {
        this.name = name;
        this.description = description;
        this.requiredParams = requiredParams;
        this.simulatedLatencyMillis = simulatedLatencyMillis;
        log.info("Initialized tool: {}", name);
    }

    @Override
    public final String name() {
        return name;
    }

    @Override
    public final String description() {
        return description;
    }

    @Autowired
    public final void setTelemetry(GenAiTelemetry telemetry) {
        this.telemetry = telemetry;
    }

    @Override
    public final Map<String, Object> execute(Map<String, Object> params) {
        Span span = telemetry.startTool(name, description, params);
        try (Scope ignored = span.makeCurrent()) {
            Map<String, Object> result = run(params);
            telemetry.toolFinished(span, result);
            return result;
        } catch (RuntimeException e) {
            telemetry.recordError(span, e);
            throw e;
        } finally {
            span.end();
        }
    }

    private Map<String, Object> run(Map<String, Object> params) {
        if (!validateParams(params)) {
            Map<String, Object> error = new LinkedHashMap<>();
            error.put("error", "Missing required parameters");
            return error;
        }
        simulateLatency();
        return doExecute(params);
    }

    protected abstract Map<String, Object> doExecute(Map<String, Object> params);

    private boolean validateParams(Map<String, Object> params) {
        List<String> missing = requiredParams.stream().filter(p -> !params.containsKey(p)).toList();
        if (!missing.isEmpty()) {
            log.error("Missing required parameters for {}: {}", name, missing);
            return false;
        }
        return true;
    }

    private void simulateLatency() {
        if (simulatedLatencyMillis <= 0) {
            return;
        }
        try {
            Thread.sleep(simulatedLatencyMillis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while executing tool " + name, e);
        }
    }
}
