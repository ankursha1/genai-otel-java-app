package com.travelplanner.agents;

import com.travelplanner.observability.GenAiTelemetry;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.context.Context;
import io.opentelemetry.context.Scope;
import org.bsc.langgraph4j.CompiledGraph;
import org.bsc.langgraph4j.GraphInput;
import org.bsc.langgraph4j.GraphRunnerException;
import org.bsc.langgraph4j.GraphStateException;
import org.bsc.langgraph4j.NodeOutput;
import org.bsc.langgraph4j.RunnableConfig;
import org.bsc.langgraph4j.StateGraph;
import org.bsc.langgraph4j.action.AsyncNodeActionWithConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.function.Supplier;

import static com.travelplanner.agents.Data.require;
import static org.bsc.langgraph4j.StateGraph.END;
import static org.bsc.langgraph4j.StateGraph.START;

/**
 * The LangGraph4j workflow: {@code START -> explorer -> organizer -> planner -> END}
 * (port of {@code backend/app/agents/workflow.py}).
 *
 * <p><b>Node errors are swallowed, like in Python.</b> When an agent throws, its node stores the message in
 * {@code error}, marks that agent incomplete and the graph carries on with the next agent. The workflow then
 * still returns {@code status="success"}, so a plan can end up {@code completed} with no recommendations
 * (for example an unparsable date makes the Organizer fail and the Planner has nothing to rank).
 * <b>FUTURE IMPROVEMENT:</b> treat a recorded {@code error} (or empty recommendations) as a failed workflow
 * so the plan is marked {@code failed} and the user gets an error message. This was left out on purpose to
 * keep the behaviour identical to the Python backend; see "Future improvements" in java-port-plan.md.
 *
 * <p>Threading: LangGraph4j runs the nodes on its own dispatcher thread. Each node therefore re-activates
 * the OpenTelemetry {@link Context} of the caller (passed through the run configuration), so spans created
 * by agents and tools are children of the caller's span.
 *
 * <p>Telemetry: the run is one {@code invoke_workflow travel_planner} span; each node runs inside an
 * {@code <name>.task} span that is its child. Tool and chat spans are children of the agent span.
 * An agent error that is swallowed (see above) is still recorded on its agent span.
 */
@Component
public class TravelPlannerWorkflow {

    private static final Logger log = LoggerFactory.getLogger(TravelPlannerWorkflow.class);

    /** Name of the workflow span ({@code gen_ai.workflow.name}). */
    public static final String WORKFLOW_NAME = "travel_planner";

    /** The nodes in execution order; the position gives the step and the trigger shown on the agent spans. */
    private static final List<String> AGENTS = List.of("explorer", "organizer", "planner");

    /** Key of the per-run values in the {@link RunnableConfig} metadata. */
    private static final String RUN = "travel_planner.run";

    /**
     * What a node needs from the caller: its trace context (holding the workflow span), the task id of the
     * workflow (the parent of the agent tasks) and the progress listener.
     */
    private record Run(Context context, String taskId, WorkflowListener listener) {
    }

    /** Stands for a null input value: LangGraph4j drops null values from the state, Python keeps them. */
    private static final Object NULL = new Object();

    /** The body of a node: reads the workflow state, runs the agent, puts the outputs into {@code update}. */
    private interface NodeBody {
        void run(Map<String, Object> state, Map<String, Object> update);
    }

    private final ExplorerAgent explorer;
    private final OrganizerAgent organizer;
    private final PlannerAgent planner;
    private final GenAiTelemetry telemetry;
    private final CompiledGraph<WorkflowState> graph;

    /** Without telemetry (tests that only look at the workflow result). */
    public TravelPlannerWorkflow(ExplorerAgent explorer, OrganizerAgent organizer, PlannerAgent planner) {
        this(explorer, organizer, planner, GenAiTelemetry.noop());
    }

    @Autowired
    public TravelPlannerWorkflow(ExplorerAgent explorer, OrganizerAgent organizer, PlannerAgent planner,
                                 GenAiTelemetry telemetry) {
        this.explorer = explorer;
        this.organizer = organizer;
        this.planner = planner;
        this.telemetry = telemetry;
        this.graph = buildGraph();
        log.info("TravelPlannerWorkflow initialized");
    }

    private CompiledGraph<WorkflowState> buildGraph() {
        try {
            StateGraph<WorkflowState> workflow = new StateGraph<>(WorkflowState::new);
            workflow.addNode("explorer", node("Explorer", "explorer", "exploration_complete", this::exploreStep));
            workflow.addNode("organizer", node("Organizer", "organizer", "organization_complete", this::organizeStep));
            workflow.addNode("planner", node("Planner", "planner", "planning_complete", this::planStep));
            workflow.addEdge(START, "explorer");
            workflow.addEdge("explorer", "organizer");
            workflow.addEdge("organizer", "planner");
            workflow.addEdge("planner", END);
            return workflow.compile();
        } catch (GraphStateException e) {
            throw new IllegalStateException("Cannot build the travel planner graph", e);
        }
    }

    // ------------------------------------------------------------------ nodes

    private AsyncNodeActionWithConfig<WorkflowState> node(String label, String agent, String completeFlag,
                                                          NodeBody body) {
        return AsyncNodeActionWithConfig.node_async((state, config) -> {
            Run run = (Run) config.metadata(RUN).orElseThrow();
            try (Scope ignored = run.context().makeCurrent()) {
                log.info("Executing {} node", label);
                // Outside the try below on purpose: a failing listener (database, WebSocket) aborts the
                // workflow, it is not an agent error.
                run.listener().nodeStarted(agent);

                Map<String, Object> update = new LinkedHashMap<>();
                update.put("current_agent", agent);
                Map<String, Object> input = withNulls(state.data());
                int index = AGENTS.indexOf(agent);
                Span agentSpan = telemetry.startAgentTask(agent, UUID.randomUUID().toString(), run.taskId(),
                        index + 1, index == 0 ? "__start__" : AGENTS.get(index - 1), input);
                boolean success = true;
                try (Scope agentScope = agentSpan.makeCurrent()) {
                    body.run(input, update);
                    log.info("{} node completed successfully", label);
                } catch (RuntimeException e) {
                    // Swallowed on purpose (see the class comment). FUTURE IMPROVEMENT: fail the workflow here.
                    log.error("Error in {} node: {}", label, message(e));
                    telemetry.recordError(agentSpan, e);
                    update.put("error", message(e));
                    update.put(completeFlag, false);
                    success = false;
                } finally {
                    Map<String, Object> output = new LinkedHashMap<>(input);
                    output.putAll(update);
                    telemetry.taskFinished(agentSpan, success, output);
                    agentSpan.end();
                }
                // Called here and not from the stream of outputs: that stream runs on the caller's thread and
                // can lag behind, so the next node may already have started.
                run.listener().nodeCompleted(agent);
                return update;
            }
        });
    }

    private void exploreStep(Map<String, Object> state, Map<String, Object> update) {
        Map<String, Object> explorerState = new LinkedHashMap<>();
        explorerState.put("location", require(state, "location"));
        explorerState.put("start_date", require(state, "start_date"));
        explorerState.put("end_date", require(state, "end_date"));
        explorerState.put("budget", require(state, "budget"));
        explorerState.put("preferences", state.getOrDefault("preferences", new ArrayList<>()));
        explorerState.put("num_travelers", state.getOrDefault("num_travelers", 2));
        explorerState.put("season", "");
        explorerState.put("places_data", new LinkedHashMap<>());
        explorerState.put("weather_data", new LinkedHashMap<>());
        explorerState.put("accommodation_data", new LinkedHashMap<>());
        explorerState.put("exploration_complete", false);

        Map<String, Object> result = explorer.explore(explorerState);

        update.put("season", require(result, "season"));
        update.put("places_data", require(result, "places_data"));
        update.put("weather_data", require(result, "weather_data"));
        update.put("accommodation_data", require(result, "accommodation_data"));
        update.put("exploration_complete", require(result, "exploration_complete"));
    }

    private void organizeStep(Map<String, Object> state, Map<String, Object> update) {
        Map<String, Object> organizerState = new LinkedHashMap<>();
        organizerState.put("location", require(state, "location"));
        organizerState.put("start_date", require(state, "start_date"));
        organizerState.put("end_date", require(state, "end_date"));
        organizerState.put("budget", require(state, "budget"));
        organizerState.put("num_travelers", state.getOrDefault("num_travelers", 2));
        organizerState.put("season", require(state, "season"));
        organizerState.put("places_data", require(state, "places_data"));
        organizerState.put("weather_data", require(state, "weather_data"));
        organizerState.put("accommodation_data", require(state, "accommodation_data"));
        organizerState.put("organized_options", new ArrayList<>());
        organizerState.put("organization_complete", false);

        Map<String, Object> result = organizer.organize(organizerState);

        update.put("organized_options", require(result, "organized_options"));
        update.put("organization_complete", require(result, "organization_complete"));
    }

    private void planStep(Map<String, Object> state, Map<String, Object> update) {
        Map<String, Object> plannerState = new LinkedHashMap<>();
        plannerState.put("location", require(state, "location"));
        plannerState.put("start_date", require(state, "start_date"));
        plannerState.put("end_date", require(state, "end_date"));
        plannerState.put("budget", require(state, "budget"));
        plannerState.put("num_travelers", state.getOrDefault("num_travelers", 2));
        plannerState.put("season", require(state, "season"));
        plannerState.put("weather_data", require(state, "weather_data"));
        plannerState.put("organized_options", require(state, "organized_options"));
        plannerState.put("final_recommendations", new ArrayList<>());
        plannerState.put("planning_complete", false);

        Map<String, Object> result = planner.plan(plannerState);

        update.put("final_recommendations", require(result, "final_recommendations"));
        update.put("planning_complete", require(result, "planning_complete"));
    }

    // ------------------------------------------------------------------ execution

    /** Runs the whole workflow without progress notifications. */
    public Map<String, Object> execute(Map<String, Object> input) {
        return execute(input, WorkflowListener.NONE);
    }

    /**
     * Runs the workflow and returns {@code {status, recommendations, exploration_data, organized_options,
     * metadata}} (or {@code {status: "error", error, recommendations: []}} when the graph itself fails).
     */
    public Map<String, Object> execute(Map<String, Object> input, WorkflowListener listener) {
        log.info("Starting workflow execution for {}", input.get("location"));
        try {
            Map<String, Object> finalState = runGraph(input, listener);
            Object error = finalState.get("error");
            if (Data.isTruthy(error)) {
                log.warn("Workflow finished with a swallowed agent error: {}", error);
            }
            log.info("Workflow execution completed successfully");
            return successResult(finalState);
        } catch (RuntimeException e) {
            String message = message(unwrap(e));
            log.error("Workflow execution failed: {}", message);
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("status", "error");
            result.put("error", message);
            result.put("recommendations", new ArrayList<>());
            return result;
        }
    }

    /** Runs the graph and returns its final state (package-private: the tests read {@code error} from it). */
    Map<String, Object> runGraph(Map<String, Object> input, WorkflowListener listener) {
        String taskId = UUID.randomUUID().toString();
        Span workflowSpan = telemetry.startWorkflow(WORKFLOW_NAME, taskId, List.of("__start__", "explorer",
                "organizer", "planner", "__end__"), List.of(List.of("__start__", "explorer"),
                List.of("explorer", "organizer"), List.of("organizer", "planner"), List.of("planner", "__end__")));
        try (Scope workflowScope = workflowSpan.makeCurrent()) {
            RunnableConfig config = RunnableConfig.builder()
                    .disableCloneState()
                    .addMetadata(RUN, new Run(Context.current(), taskId, listener))
                    .build();

            var stream = graph.stream(GraphInput.args(initialState(input)), config);
            Map<String, Object> last = null;
            boolean finished = false;
            try {
                for (NodeOutput<WorkflowState> output : stream) {
                    last = withNulls(output.state().data());
                }
                finished = true;
            } finally {
                if (!finished) {
                    stream.cancel(true);
                }
            }
            if (last == null) {
                throw new IllegalStateException("The workflow produced no state");
            }
            // A swallowed agent error leaves the workflow span OK (the plan completes) but is a failed task
            telemetry.taskFinished(workflowSpan, !Data.isTruthy(last.get("error")), last);
            return last;
        } catch (RuntimeException e) {
            telemetry.recordError(workflowSpan, unwrap(e));
            throw e;
        } finally {
            workflowSpan.end();
        }
    }

    private static Map<String, Object> initialState(Map<String, Object> input) {
        Map<String, Object> state = new LinkedHashMap<>();
        state.put("location", input.getOrDefault("location", ""));
        state.put("start_date", input.getOrDefault("start_date", ""));
        state.put("end_date", input.getOrDefault("end_date", ""));
        state.put("budget", input.getOrDefault("budget", "mid-range"));
        state.put("preferences", input.getOrDefault("preferences", new ArrayList<>()));
        state.put("num_travelers", input.getOrDefault("num_travelers", 2));
        state.replaceAll((key, value) -> value == null ? NULL : value);
        state.put("season", "");
        state.put("places_data", new LinkedHashMap<>());
        state.put("weather_data", new LinkedHashMap<>());
        state.put("accommodation_data", new LinkedHashMap<>());
        state.put("exploration_complete", false);
        state.put("organized_options", new ArrayList<>());
        state.put("organization_complete", false);
        state.put("final_recommendations", new ArrayList<>());
        state.put("planning_complete", false);
        state.put("current_agent", "");
        state.put("error", "");
        return state;
    }

    /** A copy of the state in which the null placeholders are null again. */
    private static Map<String, Object> withNulls(Map<String, Object> state) {
        Map<String, Object> copy = new LinkedHashMap<>(state);
        copy.replaceAll((key, value) -> value == NULL ? null : value);
        return copy;
    }

    private static Map<String, Object> successResult(Map<String, Object> finalState) {
        Map<String, Object> exploration = new LinkedHashMap<>();
        exploration.put("places", finalState.getOrDefault("places_data", new LinkedHashMap<>()));
        exploration.put("weather", finalState.getOrDefault("weather_data", new LinkedHashMap<>()));
        exploration.put("accommodation", finalState.getOrDefault("accommodation_data", new LinkedHashMap<>()));

        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("location", finalState.get("location"));
        metadata.put("season", finalState.get("season"));
        metadata.put("exploration_complete", finalState.get("exploration_complete"));
        metadata.put("organization_complete", finalState.get("organization_complete"));
        metadata.put("planning_complete", finalState.get("planning_complete"));

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("status", "success");
        result.put("recommendations", finalState.getOrDefault("final_recommendations", new ArrayList<>()));
        result.put("exploration_data", exploration);
        result.put("organized_options", finalState.getOrDefault("organized_options", new ArrayList<>()));
        result.put("metadata", metadata);
        return result;
    }

    // ------------------------------------------------------------------ A2A

    /**
     * A2A entry point: runs one agent. The name is case-insensitive; an unknown name returns
     * {@code {status: "error", error: "Unknown agent: <name>"}}.
     */
    public Map<String, Object> invokeAgent(String agentName, Map<String, Object> input) {
        log.info("A2A invocation of {} agent", agentName);

        String name = agentName.toLowerCase(Locale.ROOT);
        switch (name) {
            case "explorer":
                return inAgentSpan(name, () -> explorer.invoke(input));
            case "organizer":
                return inAgentSpan(name, () -> organizer.invoke(input));
            case "planner":
                return inAgentSpan(name, () -> planner.invoke(input));
            default:
                Map<String, Object> result = new LinkedHashMap<>();
                result.put("status", "error");
                result.put("error", "Unknown agent: " + agentName);
                return result;
        }
    }

    /** Runs one agent of an A2A call inside its {@code <name>.task} span (an exception is recorded and rethrown). */
    private Map<String, Object> inAgentSpan(String agent, Supplier<Map<String, Object>> call) {
        Span span = telemetry.startAgent(agent);
        try (Scope ignored = span.makeCurrent()) {
            return call.get();
        } catch (RuntimeException e) {
            telemetry.recordError(span, e);
            throw e;
        } finally {
            span.end();
        }
    }

    // ------------------------------------------------------------------ errors

    /** Python {@code str(e)}. */
    private static String message(Throwable e) {
        return e.getMessage() != null ? e.getMessage() : e.toString();
    }

    /** LangGraph4j wraps a failing node in CompletionException, GraphRunnerException and ExecutionException. */
    private static Throwable unwrap(Throwable e) {
        Throwable current = e;
        while ((current instanceof CompletionException || current instanceof ExecutionException
                || current instanceof GraphRunnerException) && current.getCause() != null) {
            current = current.getCause();
        }
        return current;
    }
}
