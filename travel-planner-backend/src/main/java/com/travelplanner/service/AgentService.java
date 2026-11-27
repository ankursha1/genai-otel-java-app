package com.travelplanner.service;

import com.travelplanner.agents.IsoDates;
import com.travelplanner.agents.TravelPlannerWorkflow;
import com.travelplanner.agents.WorkflowListener;
import com.travelplanner.domain.PlanStatus;
import com.travelplanner.domain.TravelPlan;
import com.travelplanner.repository.TravelPlanRepository;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.context.Context;
import io.opentelemetry.context.Scope;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/**
 * Runs the agent workflow for a plan, keeps the plan row and the WebSocket clients up to date, and records
 * the {@code agent_service.execute_workflow} span (port of {@code backend/app/services/agent_service.py}).
 *
 * <p>Differences from Python, all deliberate:
 * <ul>
 *   <li>Progress is real. Python writes 33/66/100% and sends the three messages <em>before</em> the workflow
 *       runs. Here each agent reports when it starts (the percentage reached so far, plus the activity message
 *       of Python) and when it finishes (33, 66, 100).</li>
 *   <li>Every database update is its own short transaction, so no connection is held during LLM calls.</li>
 *   <li>The recommendations in the {@code complete} message have their dates as ISO strings.</li>
 * </ul>
 */
@Service
public class AgentService {

    private static final Logger log = LoggerFactory.getLogger(AgentService.class);

    private static final int ERROR_MESSAGE_LENGTH = 1000;

    private static final AttributeKey<String> AGENT = AttributeKey.stringKey("agent");
    private static final AttributeKey<Long> PROGRESS = AttributeKey.longKey("progress");

    /** What the plan shows while an agent works (the messages of the Python service). */
    private static final Map<String, String> ACTIVITY = Map.of(
            "explorer", "Exploring destinations and gathering information...",
            "organizer", "Organizing itinerary and checking availability...",
            "planner", "Creating final recommendations...");
    private static final List<String> ORDER = List.of("explorer", "organizer", "planner");
    /** Progress when an agent starts and when it has finished, in the order of {@link #ORDER}. */
    private static final int[] BEFORE = {0, 33, 66};
    private static final int[] AFTER = {33, 66, 100};

    private final TravelPlannerWorkflow workflow;
    private final TravelPlanRepository plans;
    private final TransactionTemplate transactions;
    private final WebSocketManager webSockets;
    private final Tracer tracer;

    private final ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();
    /** Runs a task with the OpenTelemetry context of the thread that submitted it. */
    private final Executor executor = Context.taskWrapping(threads);

    public AgentService(TravelPlannerWorkflow workflow, TravelPlanRepository plans,
                        TransactionTemplate transactions, WebSocketManager webSockets, Tracer tracer) {
        this.workflow = workflow;
        this.plans = plans;
        this.transactions = transactions;
        this.webSockets = webSockets;
        this.tracer = tracer;
    }

    @PreDestroy
    void shutdown() {
        threads.shutdown();
    }

    /**
     * Starts the workflow in the background (the caller's trace context is carried over). The returned future
     * always completes normally; failures are recorded on the plan.
     */
    public CompletableFuture<Void> executeWorkflowAsync(String planId, Map<String, Object> input) {
        return CompletableFuture.runAsync(() -> {
            try {
                executeWorkflow(planId, input);
            } catch (RuntimeException e) {
                // executeWorkflow already handles workflow errors; this is a failure of the error handling itself
                log.error("Unexpected failure while running the workflow of plan {}", planId, e);
            }
        }, executor);
    }

    /** Runs the workflow on the calling thread. Never throws for a failed workflow: the plan is marked failed. */
    public void executeWorkflow(String planId, Map<String, Object> input) {
        Span span = tracer.spanBuilder("agent_service.execute_workflow").startSpan();
        try (Scope ignored = span.makeCurrent()) {
            span.setAttribute("travel.plan_id", planId);
            span.setAttribute("travel.location", text(input.get("location")));
            span.setAttribute("travel.budget", text(input.get("budget")));
            span.setAttribute("travel.num_travelers", input.get("num_travelers") instanceof Number n ? n.longValue() : 0L);
            boolean planFound = false;
            try {
                if (!plans.existsById(planId)) {
                    log.error("Plan {} not found", planId);
                    span.setAttribute("travel.plan_found", false);
                    return;
                }
                planFound = true;
                span.setAttribute("travel.plan_found", true);
                log.info("Starting LangGraph workflow for plan {}", planId);

                Map<String, Object> result = workflow.execute(input, new ProgressListener(planId, span));
                span.setAttribute("travel.workflow_status", text(result.getOrDefault("status", "unknown")));

                if ("success".equals(result.get("status"))) {
                    complete(planId, result, span);
                    log.info("Workflow completed successfully for plan {}", planId);
                } else {
                    Object error = result.get("error");
                    throw new IllegalStateException(error != null ? error.toString() : "Unknown error");
                }
            } catch (RuntimeException e) {
                log.error("Workflow error for plan {}: {}", planId, e.getMessage());
                span.recordException(e);
                String message = e.getMessage() != null ? e.getMessage() : e.toString();
                span.setStatus(StatusCode.ERROR, message);
                if (planFound) {
                    fail(planId, message);
                    span.setAttribute("travel.final_status", PlanStatus.FAILED.value());
                }
                webSockets.sendError(planId, message);
            }
        } finally {
            span.end();
        }
    }

    /** A2A: runs one agent. */
    public Map<String, Object> invokeAgent(String agentName, Map<String, Object> input) {
        log.info("A2A invocation of {} agent", agentName);
        return workflow.invokeAgent(agentName, input);
    }

    // ------------------------------------------------------------------ plan updates

    @SuppressWarnings("unchecked")
    private void complete(String planId, Map<String, Object> result, Span span) {
        Map<String, Object> exploration = (Map<String, Object>) IsoDates.serialize(
                result.getOrDefault("exploration_data", Map.of()));
        List<Map<String, Object>> options = (List<Map<String, Object>>) IsoDates.serialize(
                result.getOrDefault("organized_options", new ArrayList<>()));
        List<Map<String, Object>> recommendations = (List<Map<String, Object>>) IsoDates.serialize(
                result.getOrDefault("recommendations", new ArrayList<>()));
        span.setAttribute("travel.recommendations_count", (long) recommendations.size());

        update(planId, plan -> {
            plan.setExplorationData(exploration);
            plan.setOrganizedOptions(options);
            plan.setFinalRecommendations(recommendations);
            plan.setStatus(PlanStatus.COMPLETED);
            plan.setCompletedAt(LocalDateTime.now(ZoneOffset.UTC));
        });
        span.setAttribute("travel.final_status", PlanStatus.COMPLETED.value());

        webSockets.sendCompletion(planId, recommendations);
    }

    private void fail(String planId, String message) {
        String stored = message.length() > ERROR_MESSAGE_LENGTH ? message.substring(0, ERROR_MESSAGE_LENGTH) : message;
        update(planId, plan -> {
            plan.setStatus(PlanStatus.FAILED);
            plan.setErrorMessage(stored);
        });
    }

    /** Changes the plan in its own short transaction; a plan deleted meanwhile is skipped. */
    private void update(String planId, Consumer<TravelPlan> change) {
        transactions.executeWithoutResult(status -> plans.findById(planId).ifPresent(change));
    }

    private static String text(Object value) {
        return value == null ? "" : value.toString();
    }

    /** Writes the progress of each agent to the plan and sends it to the WebSocket clients, after the commit. */
    private final class ProgressListener implements WorkflowListener {

        private final String planId;
        private final Span span;

        ProgressListener(String planId, Span span) {
            this.planId = planId;
            this.span = span;
        }

        @Override
        public void nodeStarted(String agent) {
            int index = ORDER.indexOf(agent);
            report(agent, BEFORE[index]);
            // Python records the percentage the agent reaches (33/66/100) on this event.
            span.addEvent("workflow_phase_started", Attributes.of(AGENT, agent, PROGRESS, (long) AFTER[index]));
        }

        @Override
        public void nodeCompleted(String agent) {
            report(agent, AFTER[ORDER.indexOf(agent)]);
        }

        private void report(String agent, int progress) {
            String message = ACTIVITY.get(agent);
            update(planId, plan -> {
                plan.setCurrentAgent(agent);
                plan.setProgressPercentage(progress);
                plan.setProgressMessage(message);
            });
            webSockets.sendProgressUpdate(planId, agent, progress, message);
        }
    }
}
