package com.travelplanner.api;

import com.fasterxml.jackson.databind.node.TextNode;
import com.travelplanner.api.dto.TravelPlanInput;
import com.travelplanner.api.validation.PyInts;
import com.travelplanner.api.validation.RequestBodies;
import com.travelplanner.api.validation.RequestValidationException;
import com.travelplanner.api.validation.ValidationError;
import com.travelplanner.domain.PlanStatus;
import com.travelplanner.domain.TravelPlan;
import com.travelplanner.domain.User;
import com.travelplanner.repository.TravelPlanRepository;
import com.travelplanner.security.CurrentUserService;
import com.travelplanner.service.AgentService;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.context.Scope;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Port of backend/app/api/v1/endpoints/travel_plans.py. Like the Python version, all endpoints use the demo user. */
@RestController
@RequestMapping("${app.api-v1-prefix}/travel-plans")
public class TravelPlanController {

    private final TravelPlanRepository plans;
    private final CurrentUserService currentUser;
    private final AgentService agentService;
    private final TransactionTemplate transactions;
    private final Tracer tracer;

    public TravelPlanController(TravelPlanRepository plans, CurrentUserService currentUser, AgentService agentService,
                                TransactionTemplate transactions, Tracer tracer) {
        this.plans = plans;
        this.currentUser = currentUser;
        this.agentService = agentService;
        this.transactions = transactions;
        this.tracer = tracer;
    }

    /** Creates the plan and starts the agent workflow in the background. */
    @PostMapping
    public ResponseEntity<Map<String, Object>> create(HttpServletRequest request) {
        TravelPlanInput input = TravelPlanInput.parse(RequestBodies.object(request));
        User user = currentUser.demoUser();

        Span span = tracer.spanBuilder("travel_plans.create").startSpan();
        try (Scope ignored = span.makeCurrent()) {
            span.setAttribute("travel.location", input.location());
            span.setAttribute("travel.group_size", (long) input.groupSize());
            span.setAttribute("travel.budget", input.budget());
            span.setAttribute("travel.interests_count", (long) input.interests().size());
            try {
                String planId = UUID.randomUUID().toString();
                span.setAttribute("travel.plan_id", planId);

                Map<String, Object> preferences = new LinkedHashMap<>();
                preferences.put("interests", new ArrayList<>(input.interests()));
                preferences.put("pace", input.pace());
                TravelPlan plan = plans.saveAndFlush(new TravelPlan(planId, user, input.location(), input.startDate(),
                        input.endDate(), input.groupSize(), input.budget(), preferences, PlanStatus.PROCESSING));
                span.setAttribute("travel.plan_status", plan.getStatus().value());

                agentService.executeWorkflowAsync(planId, input.toWorkflowInput());
                span.setAttribute("travel.background_workflow_scheduled", true);

                Map<String, Object> body = new LinkedHashMap<>();
                body.put("plan_id", planId);
                body.put("status", "processing");
                body.put("message", "Travel plan creation initiated. Connect via WebSocket for real-time updates.");
                return json(HttpStatus.ACCEPTED, body);
            } catch (RuntimeException e) {
                span.recordException(e);
                String message = e.getMessage() != null ? e.getMessage() : e.toString();
                span.setStatus(StatusCode.ERROR, message);
                throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, message);
            }
        } finally {
            span.end();
        }
    }

    @GetMapping
    public ResponseEntity<List<Map<String, Object>>> all() {
        User user = currentUser.demoUser();
        List<Map<String, Object>> body = new ArrayList<>();
        for (TravelPlan plan : plans.findByUserIdOrderByCreatedAtDesc(user.getId())) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", plan.getId());
            item.put("location", plan.getLocation());
            item.put("start_date", PyDateTime.iso(plan.getStartDate()));
            item.put("end_date", PyDateTime.iso(plan.getEndDate()));
            item.put("status", plan.getStatus().value());
            item.put("created_at", PyDateTime.iso(plan.getCreatedAt()));
            item.put("budget", plan.getBudget());
            item.put("group_size", plan.getGroupSize());
            body.add(item);
        }
        return json(HttpStatus.OK, body);
    }

    @GetMapping("/saved")
    public ResponseEntity<List<Map<String, Object>>> saved() {
        User user = currentUser.demoUser();
        List<Map<String, Object>> body = new ArrayList<>();
        for (TravelPlan plan : plans.findByUserIdAndStatusOrderByCreatedAtDesc(user.getId(), PlanStatus.COMPLETED)) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", plan.getId());
            item.put("location", plan.getLocation());
            item.put("start_date", PyDateTime.iso(plan.getStartDate()));
            item.put("end_date", PyDateTime.iso(plan.getEndDate()));
            item.put("group_size", plan.getGroupSize());
            item.put("budget", plan.getBudget());
            item.put("preferences", plan.getPreferences());
            item.put("status", plan.getStatus().value());
            item.put("current_agent", plan.getCurrentAgent());
            item.put("progress_percentage", plan.getProgressPercentage());
            item.put("final_recommendations", plan.getFinalRecommendations());
            item.put("created_at", PyDateTime.iso(plan.getCreatedAt()));
            item.put("completed_at", PyDateTime.iso(plan.getCompletedAt()));
            body.add(item);
        }
        return json(HttpStatus.OK, body);
    }

    @GetMapping("/{planId}/status")
    public ResponseEntity<Map<String, Object>> status(@PathVariable String planId) {
        TravelPlan plan = find(planId);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("plan_id", plan.getId());
        body.put("status", plan.getStatus().value());
        body.put("current_agent", plan.getCurrentAgent());
        body.put("progress_percentage", plan.getProgressPercentage());
        body.put("progress_message", plan.getProgressMessage());
        body.put("created_at", PyDateTime.iso(plan.getCreatedAt()));
        return json(HttpStatus.OK, body);
    }

    @GetMapping("/{planId}/results")
    public ResponseEntity<Map<String, Object>> results(@PathVariable String planId) {
        TravelPlan plan = find(planId);
        requireCompleted(plan);

        Map<String, Object> dates = new LinkedHashMap<>();
        dates.put("start", PyDateTime.iso(plan.getStartDate()));
        dates.put("end", PyDateTime.iso(plan.getEndDate()));
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("location", plan.getLocation());
        input.put("dates", dates);
        input.put("group_size", plan.getGroupSize());
        input.put("budget", plan.getBudget());

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("plan_id", plan.getId());
        body.put("recommendations", Recommendations.project(plan.getFinalRecommendations()));
        body.put("input", input);
        return json(HttpStatus.OK, body);
    }

    /**
     * Marks an option as selected. Like the Python endpoint this only changes {@code updated_at}: Python puts
     * {@code selected_option} into {@code preferences} by mutating the JSON in place, which SQLAlchemy does not
     * notice, so the choice is never stored. That is kept on purpose (see "Future improvements" in java-port-plan.md).
     */
    @PostMapping("/{planId}/select/{optionRank}")
    public ResponseEntity<Map<String, Object>> select(@PathVariable String planId, @PathVariable String optionRank) {
        BigInteger rank;
        try {
            rank = PyInts.fromString(optionRank);
        } catch (PyInts.IntFailure failure) {
            throw new RequestValidationException(new ValidationError(failure.type(), List.of("path", "option_rank"),
                    failure.msg(), TextNode.valueOf(optionRank), null));
        }
        TravelPlan plan = find(planId);
        requireCompleted(plan);

        List<Map<String, Object>> recommendations = plan.getFinalRecommendations();
        int count = recommendations == null ? 0 : recommendations.size();
        if (count == 0 || rank.compareTo(BigInteger.ONE) < 0 || rank.compareTo(BigInteger.valueOf(count)) > 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Invalid option rank. Must be between 1 and " + count);
        }

        transactions.executeWithoutResult(status -> plans.findById(planId).ifPresent(TravelPlan::touch));

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("message", "Option " + rank + " selected successfully");
        body.put("plan_id", plan.getId());
        body.put("selected_option", rank);
        return json(HttpStatus.OK, body);
    }

    @DeleteMapping("/{planId}")
    public ResponseEntity<Void> delete(@PathVariable String planId) {
        TravelPlan plan = find(planId);
        plans.delete(plan);
        return ResponseEntity.noContent().build();
    }

    private TravelPlan find(String planId) {
        User user = currentUser.demoUser();
        return plans.findByIdAndUserId(planId, user.getId())
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Travel plan not found"));
    }

    private static void requireCompleted(TravelPlan plan) {
        if (plan.getStatus() != PlanStatus.COMPLETED) {
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "Plan not completed yet. Current status: " + plan.getStatus().value());
        }
    }

    private static <T> ResponseEntity<T> json(HttpStatus status, T body) {
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON).body(body);
    }
}
