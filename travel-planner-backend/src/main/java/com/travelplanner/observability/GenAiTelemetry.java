package com.travelplanner.observability;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.travelplanner.config.AppProperties;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.output.FinishReason;
import dev.langchain4j.model.output.TokenUsage;
import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.metrics.DoubleHistogram;
import io.opentelemetry.api.metrics.LongHistogram;
import io.opentelemetry.api.metrics.Meter;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanBuilder;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.api.trace.Tracer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Creates the OpenTelemetry GenAI spans (workflow, agent, tool, chat) with the attribute names of the GenAI
 * semantic conventions, so that business code only says <em>what</em> runs. Only {@code gen_ai.*} attributes
 * are set (no vendor specific ones), as recommended for IBM Instana.
 *
 * <p>Span tree: {@code invoke_agent} (the workflow) > {@code <agent>.task} > {@code <tool>.tool} and
 * {@code <provider>.chat}. The names follow what Instana's Task View recognises (agent task spans have operation
 * {@code execute_task}, tool span names end in {@code .tool}, LLM span names end in {@code .chat}).
 * Parents come from the current context: whoever starts a span makes it current
 * ({@link Span#makeCurrent()}) while its children run.
 *
 * <p>Every chat call also records the two GenAI client metrics that Instana's GenAI dashboard shows:
 * {@code gen_ai.client.token.usage} and {@code gen_ai.client.operation.duration}.
 *
 * <p>Prompts, completions, tool arguments and tool results can contain user data. They are only recorded when
 * content capture is on ({@code OTEL_CAPTURE_CONTENT=true}).
 *
 * <p>The attribute names are defined here instead of coming from the (alpha) semconv artifact. The GenAI
 * conventions are still evolving; see "Decisions recorded by the spike" in java-port-plan.md.
 */
@Component
public class GenAiTelemetry {

    public static final String CHAT = "chat";
    public static final String EXECUTE_TASK = "execute_task";
    public static final String EXECUTE_TOOL = "execute_tool";
    /** Operation of the workflow span: Task View recognises a LangGraph workflow by {@code invoke_agent}. */
    public static final String INVOKE_AGENT = "invoke_agent";

    public static final String TOKEN_USAGE_METRIC = "gen_ai.client.token.usage";
    public static final String OPERATION_DURATION_METRIC = "gen_ai.client.operation.duration";
    public static final AttributeKey<String> TOKEN_TYPE = AttributeKey.stringKey("gen_ai.token.type");

    public static final AttributeKey<String> OPERATION_NAME = AttributeKey.stringKey("gen_ai.operation.name");
    public static final AttributeKey<String> PROVIDER_NAME = AttributeKey.stringKey("gen_ai.provider.name");
    public static final AttributeKey<String> WORKFLOW_NAME = AttributeKey.stringKey("gen_ai.workflow.name");
    public static final AttributeKey<String> AGENT_NAME = AttributeKey.stringKey("gen_ai.agent.name");
    public static final AttributeKey<String> TOOL_NAME = AttributeKey.stringKey("gen_ai.tool.name");
    public static final AttributeKey<String> TOOL_TYPE = AttributeKey.stringKey("gen_ai.tool.type");
    public static final AttributeKey<String> TOOL_DESCRIPTION = AttributeKey.stringKey("gen_ai.tool.description");
    public static final AttributeKey<String> TOOL_CALL_ARGUMENTS = AttributeKey.stringKey("gen_ai.tool.call.arguments");
    public static final AttributeKey<String> TOOL_CALL_RESULT = AttributeKey.stringKey("gen_ai.tool.call.result");
    public static final AttributeKey<String> REQUEST_MODEL = AttributeKey.stringKey("gen_ai.request.model");
    public static final AttributeKey<Double> REQUEST_TEMPERATURE = AttributeKey.doubleKey("gen_ai.request.temperature");
    public static final AttributeKey<Double> REQUEST_TOP_P = AttributeKey.doubleKey("gen_ai.request.top_p");
    public static final AttributeKey<Long> REQUEST_MAX_TOKENS = AttributeKey.longKey("gen_ai.request.max_tokens");
    public static final AttributeKey<String> RESPONSE_MODEL = AttributeKey.stringKey("gen_ai.response.model");
    public static final AttributeKey<String> RESPONSE_ID = AttributeKey.stringKey("gen_ai.response.id");
    public static final AttributeKey<List<String>> RESPONSE_FINISH_REASONS =
            AttributeKey.stringArrayKey("gen_ai.response.finish_reasons");
    public static final AttributeKey<Long> USAGE_INPUT_TOKENS = AttributeKey.longKey("gen_ai.usage.input_tokens");
    public static final AttributeKey<Long> USAGE_OUTPUT_TOKENS = AttributeKey.longKey("gen_ai.usage.output_tokens");
    public static final AttributeKey<String> INPUT_MESSAGES = AttributeKey.stringKey("gen_ai.input.messages");
    public static final AttributeKey<String> OUTPUT_MESSAGES = AttributeKey.stringKey("gen_ai.output.messages");
    public static final AttributeKey<String> SERVER_ADDRESS = AttributeKey.stringKey("server.address");
    public static final AttributeKey<Long> SERVER_PORT = AttributeKey.longKey("server.port");
    public static final AttributeKey<String> ERROR_TYPE = AttributeKey.stringKey("error.type");

    // Task attributes (agent and workflow spans).
    public static final AttributeKey<String> TASK_NAME = AttributeKey.stringKey("gen_ai.task.name");
    public static final AttributeKey<String> TASK_ID = AttributeKey.stringKey("gen_ai.task.id");
    public static final AttributeKey<String> TASK_PARENT_ID = AttributeKey.stringKey("gen_ai.task.parent.id");
    public static final AttributeKey<String> TASK_STATUS = AttributeKey.stringKey("gen_ai.task.status");
    public static final AttributeKey<String> TASK_INPUT = AttributeKey.stringKey("gen_ai.task.input");
    public static final AttributeKey<String> TASK_OUTPUT = AttributeKey.stringKey("gen_ai.task.output");
    public static final AttributeKey<List<String>> WORKFLOW_NODES = AttributeKey.stringArrayKey("gen_ai.workflow.nodes");
    /** Edges as {@code "source:target"} strings. */
    public static final AttributeKey<List<String>> WORKFLOW_EDGES = AttributeKey.stringArrayKey("gen_ai.workflow.edges");
    /** {@code gen_ai.provider.name} of the workflow and agent spans (the framework that runs the tasks). */
    private static final String ORCHESTRATOR = "langgraph";

    private static final ObjectMapper JSON = new ObjectMapper()
            .findAndRegisterModules()
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    private final Tracer tracer;
    private final boolean captureContent;
    private final LongHistogram tokenUsage;
    private final DoubleHistogram operationDuration;

    @Autowired
    public GenAiTelemetry(Tracer tracer, Meter meter, AppProperties properties) {
        this(tracer, meter, properties.telemetry() != null && properties.telemetry().captureContent());
    }

    /** Spans only: the metrics go to a no-op meter. */
    public GenAiTelemetry(Tracer tracer, boolean captureContent) {
        this(tracer, OpenTelemetry.noop().getMeter(TelemetryConfig.TRACER_NAME), captureContent);
    }

    public GenAiTelemetry(Tracer tracer, Meter meter, boolean captureContent) {
        this.tracer = tracer;
        this.captureContent = captureContent;
        this.tokenUsage = meter.histogramBuilder(TOKEN_USAGE_METRIC)
                .setDescription("Number of input and output tokens used")
                .setUnit("{token}")
                .ofLongs()
                .build();
        this.operationDuration = meter.histogramBuilder(OPERATION_DURATION_METRIC)
                .setDescription("GenAI operation duration")
                .setUnit("s")
                .build();
    }

    /** A telemetry that records nothing: used by code that is built by hand (tests) without a tracer. */
    public static GenAiTelemetry noop() {
        return new GenAiTelemetry(OpenTelemetry.noop().getTracer(TelemetryConfig.TRACER_NAME), false);
    }

    public boolean captureContent() {
        return captureContent;
    }

    // ------------------------------------------------------------------ workflow, agent, tool

    /**
     * {@code invoke_agent <name>} for the workflow. The caller makes it current, and ends it with
     * {@link #taskFinished} (or {@link #recordError}) and {@code end()}. {@code nodes} and {@code edges}
     * describe the graph; each edge is recorded as {@code "source:target"}.
     */
    public Span startWorkflow(String workflowName, String taskId, List<String> nodes, List<List<String>> edges) {
        List<String> edgeNames = edges.stream().map(edge -> edge.get(0) + ":" + edge.get(1)).toList();
        return tracer.spanBuilder(INVOKE_AGENT + " " + workflowName)
                .setSpanKind(SpanKind.INTERNAL)
                .setAttribute(OPERATION_NAME, INVOKE_AGENT)
                .setAttribute(WORKFLOW_NAME, workflowName)
                .setAttribute(PROVIDER_NAME, ORCHESTRATOR)
                .setAttribute(TASK_NAME, workflowName)
                .setAttribute(TASK_ID, taskId)
                .setAttribute(WORKFLOW_NODES, nodes)
                .setAttribute(WORKFLOW_EDGES, edgeNames)
                .startSpan();
    }

    /**
     * {@code <name>.task} with operation {@code execute_task}, without task data (an agent called on its own,
     * through A2A).
     */
    public Span startAgent(String agentName) {
        return tracer.spanBuilder(agentName + ".task")
                .setSpanKind(SpanKind.INTERNAL)
                .setAttribute(OPERATION_NAME, EXECUTE_TASK)
                .setAttribute(AGENT_NAME, agentName)
                .setAttribute(TASK_NAME, agentName)
                .setAttribute(PROVIDER_NAME, ORCHESTRATOR)
                .startSpan();
    }

    /**
     * {@code <name>.task} (operation {@code execute_task}) for one node of the workflow, with the task
     * attributes: id, parent (the workflow's task id) and, when content capture is on, the input state.
     */
    public Span startAgentTask(String agentName, String taskId, String parentTaskId, Map<String, Object> input) {
        Span span = tracer.spanBuilder(agentName + ".task")
                .setSpanKind(SpanKind.INTERNAL)
                .setAttribute(OPERATION_NAME, EXECUTE_TASK)
                .setAttribute(AGENT_NAME, agentName)
                .setAttribute(PROVIDER_NAME, ORCHESTRATOR)
                .setAttribute(TASK_NAME, agentName)
                .setAttribute(TASK_ID, taskId)
                .setAttribute(TASK_PARENT_ID, parentTaskId)
                .startSpan();
        if (captureContent) {
            span.setAttribute(TASK_INPUT, toJson(Map.of("inputs", input)));
        }
        return span;
    }

    /**
     * Marks a workflow or agent task as finished: {@code gen_ai.task.status} is {@code success} or
     * {@code failure} (a swallowed agent error is a failure of the task even though the span ends normally) and,
     * with content capture on, the output state is recorded.
     */
    public void taskFinished(Span span, boolean success, Map<String, Object> output) {
        span.setAttribute(TASK_STATUS, success ? "success" : "failure");
        if (captureContent && output != null) {
            span.setAttribute(TASK_OUTPUT, toJson(Map.of("outputs", output)));
        }
    }

    /**
     * {@code <name>.tool} (Task View needs the suffix). The provider is set so that the span passes Instana's
     * GenAI span filter. The caller makes it current and ends it.
     */
    public Span startTool(String toolName, String description, Map<String, Object> arguments) {
        SpanBuilder builder = tracer.spanBuilder(toolName + ".tool")
                .setSpanKind(SpanKind.INTERNAL)
                .setAttribute(OPERATION_NAME, EXECUTE_TOOL)
                .setAttribute(PROVIDER_NAME, ORCHESTRATOR)
                .setAttribute(TOOL_NAME, toolName)
                .setAttribute(TOOL_TYPE, "function");
        if (description != null) {
            builder.setAttribute(TOOL_DESCRIPTION, description);
        }
        if (captureContent) {
            builder.setAttribute(TOOL_CALL_ARGUMENTS, toJson(arguments));
        }
        return builder.startSpan();
    }

    /**
     * Records the outcome of a tool call. A tool reports a failure by returning an {@code error} entry
     * (for example "Missing required parameters"); that is an error for the span, not an exception.
     */
    public void toolFinished(Span span, Map<String, Object> result) {
        if (captureContent) {
            span.setAttribute(TOOL_CALL_RESULT, toJson(result));
        }
        if (result != null && result.get("error") != null) {
            span.setAttribute(ERROR_TYPE, "tool_error");
            span.setStatus(StatusCode.ERROR, String.valueOf(result.get("error")));
        }
    }

    /** Records an exception on the span and marks it as failed. */
    public void recordError(Span span, Throwable error) {
        span.recordException(error);
        span.setAttribute(ERROR_TYPE, error.getClass().getName());
        span.setAttribute(TASK_STATUS, "failure");
        span.setStatus(StatusCode.ERROR, error.getMessage() != null ? error.getMessage() : error.toString());
    }

    // ------------------------------------------------------------------ chat

    /** A chat request in flight: its span, and what the metrics need when it ends. */
    public record ChatCall(Span span, String provider, String requestModel, long startNanos) {
    }

    /**
     * {@code <provider>.chat} for one request to the model (Task View recognises LLM spans whose name ends in
     * {@code .chat}). It is not made current (nothing runs inside it); the caller ends it with
     * {@link #chatFinished} or {@link #chatFailed}. {@code serverAddress} and {@code serverPort} may be null/0.
     */
    public ChatCall startChat(String provider, String serverAddress, int serverPort, ChatRequest request) {
        String model = request.modelName();
        SpanBuilder builder = tracer.spanBuilder(provider + "." + CHAT)
                .setSpanKind(SpanKind.CLIENT)
                .setAttribute(OPERATION_NAME, CHAT)
                .setAttribute(PROVIDER_NAME, provider);
        if (model != null) {
            builder.setAttribute(REQUEST_MODEL, model);
        }
        if (request.temperature() != null) {
            builder.setAttribute(REQUEST_TEMPERATURE, request.temperature());
        }
        if (request.topP() != null) {
            builder.setAttribute(REQUEST_TOP_P, request.topP());
        }
        if (request.maxOutputTokens() != null) {
            builder.setAttribute(REQUEST_MAX_TOKENS, request.maxOutputTokens().longValue());
        }
        if (serverAddress != null && !serverAddress.isBlank()) {
            builder.setAttribute(SERVER_ADDRESS, serverAddress);
            if (serverPort > 0) {
                builder.setAttribute(SERVER_PORT, (long) serverPort);
            }
        }
        if (captureContent) {
            builder.setAttribute(INPUT_MESSAGES, toJson(inputMessages(request.messages())));
        }
        return new ChatCall(builder.startSpan(), provider, model, System.nanoTime());
    }

    /** Adds the response data to the chat span, records the metrics and ends the span. */
    public void chatFinished(ChatCall call, ChatResponse response) {
        Span span = call.span();
        try {
            String responseModel = response.modelName() != null ? response.modelName() : call.requestModel();
            if (response.modelName() != null) {
                span.setAttribute(RESPONSE_MODEL, response.modelName());
            }
            if (response.id() != null) {
                span.setAttribute(RESPONSE_ID, response.id());
            }
            FinishReason finishReason = response.finishReason();
            if (finishReason != null) {
                span.setAttribute(RESPONSE_FINISH_REASONS, List.of(finishReason(finishReason)));
            }
            Attributes metricAttributes = metricAttributes(call.provider(), responseModel);
            TokenUsage usage = response.tokenUsage();
            if (usage != null) {
                if (usage.inputTokenCount() != null) {
                    span.setAttribute(USAGE_INPUT_TOKENS, usage.inputTokenCount().longValue());
                    recordTokens(usage.inputTokenCount().longValue(), "input", metricAttributes);
                }
                if (usage.outputTokenCount() != null) {
                    span.setAttribute(USAGE_OUTPUT_TOKENS, usage.outputTokenCount().longValue());
                    recordTokens(usage.outputTokenCount().longValue(), "output", metricAttributes);
                }
            }
            if (captureContent && response.aiMessage() != null) {
                span.setAttribute(OUTPUT_MESSAGES, toJson(outputMessages(response.aiMessage(), finishReason)));
            }
            operationDuration.record(secondsSince(call), metricAttributes);
        } finally {
            span.end();
        }
    }

    /** Records the failure on the chat span, the duration metric (with {@code error.type}) and ends the span. */
    public void chatFailed(ChatCall call, Throwable error) {
        try {
            recordError(call.span(), error);
            operationDuration.record(secondsSince(call), Attributes.builder()
                    .putAll(metricAttributes(call.provider(), call.requestModel()))
                    .put(ERROR_TYPE, error.getClass().getName())
                    .build());
        } finally {
            call.span().end();
        }
    }

    private static Attributes metricAttributes(String provider, String model) {
        var builder = Attributes.builder()
                .put(OPERATION_NAME, CHAT)
                .put(PROVIDER_NAME, provider);
        if (model != null) {
            builder.put(RESPONSE_MODEL, model);
        }
        return builder.build();
    }

    private void recordTokens(long count, String type, Attributes attributes) {
        tokenUsage.record(count, Attributes.builder().putAll(attributes).put(TOKEN_TYPE, type).build());
    }

    private static double secondsSince(ChatCall call) {
        return (System.nanoTime() - call.startNanos()) / 1_000_000_000.0;
    }

    // ------------------------------------------------------------------ content (opt-in)

    private static List<Map<String, Object>> inputMessages(List<ChatMessage> messages) {
        List<Map<String, Object>> result = new ArrayList<>();
        for (ChatMessage message : messages) {
            String role;
            String text;
            if (message instanceof SystemMessage system) {
                role = "system";
                text = system.text();
            } else if (message instanceof UserMessage user) {
                role = "user";
                text = user.hasSingleText() ? user.singleText() : user.toString();
            } else if (message instanceof AiMessage ai) {
                role = "assistant";
                text = ai.text();
            } else {
                role = message.type().name().toLowerCase(Locale.ROOT);
                text = message.toString();
            }
            result.add(Map.of("role", role, "parts", List.of(Map.of("type", "text", "content", String.valueOf(text)))));
        }
        return result;
    }

    private static List<Map<String, Object>> outputMessages(AiMessage message, FinishReason finishReason) {
        return List.of(Map.of(
                "role", "assistant",
                "parts", List.of(Map.of("type", "text", "content", String.valueOf(message.text()))),
                "finish_reason", finishReason != null ? finishReason(finishReason) : ""));
    }

    /** The finish reason in the words of the semantic conventions. */
    static String finishReason(FinishReason reason) {
        return switch (reason) {
            case STOP -> "stop";
            case LENGTH -> "length";
            case TOOL_EXECUTION -> "tool_call";
            case CONTENT_FILTER -> "content_filter";
            case OTHER -> "other";
        };
    }

    private static String toJson(Object value) {
        try {
            return JSON.writeValueAsString(value);
        } catch (Exception e) {
            return String.valueOf(value);
        }
    }
}
