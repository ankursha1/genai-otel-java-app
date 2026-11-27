package com.travelplanner.api;

import com.travelplanner.agents.IsoDates;
import com.travelplanner.api.dto.AgentInvokeRequest;
import com.travelplanner.api.validation.RequestBodies;
import com.travelplanner.service.AgentService;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** A2A endpoints (port of backend/app/api/v1/endpoints/agents.py). */
@RestController
@RequestMapping("${app.api-v1-prefix}/agents")
public class AgentController {

    private static final Logger log = LoggerFactory.getLogger(AgentController.class);

    private static final List<String> VALID_AGENTS = List.of("explorer", "organizer", "planner");

    private final AgentService agentService;

    public AgentController(AgentService agentService) {
        this.agentService = agentService;
    }

    @PostMapping("/invoke")
    public ResponseEntity<Map<String, Object>> invoke(HttpServletRequest request) {
        AgentInvokeRequest invocation = AgentInvokeRequest.parse(RequestBodies.object(request));
        Map<String, Object> result = run(invocation);
        // a result that does not fit the response model is not an HTTP error of the endpoint: plain 500, like FastAPI
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).body(response(result));
    }

    private Map<String, Object> run(AgentInvokeRequest invocation) {
        try {
            log.info("A2A invocation request for agent: {}", invocation.agentName());
            String name = invocation.agentName().toLowerCase(Locale.ROOT);
            if (!VALID_AGENTS.contains(name)) {
                throw new ApiException(HttpStatus.BAD_REQUEST,
                        "Invalid agent name. Must be one of: " + String.join(", ", VALID_AGENTS));
            }

            Map<String, Object> result = agentService.invokeAgent(name, invocation.inputData());
            if ("error".equals(result.get("status"))) {
                Object error = result.containsKey("error") ? result.get("error") : "Agent execution failed";
                throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, String.valueOf(error));
            }
            return result;
        } catch (ApiException e) {
            throw e;
        } catch (RuntimeException e) {
            log.error("Error invoking agent {}: {}", invocation.agentName(), e.getMessage());
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, e.getMessage() != null ? e.getMessage() : e.toString());
        }
    }

    /** The {@code AgentInvokeResponse} model: exactly these four keys, all required. */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> response(Map<String, Object> result) {
        Map<String, Object> plain = (Map<String, Object>) IsoDates.serialize(result);
        if (!(plain.get("agent") instanceof String) || !(plain.get("status") instanceof String)
                || !(plain.get("data") instanceof Map) || !(plain.get("summary") instanceof Map)) {
            throw new IllegalStateException("The agent result does not match AgentInvokeResponse");
        }
        Map<String, Object> body = new LinkedHashMap<>();
        for (String key : List.of("agent", "status", "data", "summary")) {
            body.put(key, plain.get(key));
        }
        return body;
    }

    @GetMapping("/status")
    public ResponseEntity<Map<String, Object>> status() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("agents", List.of(
                agent("explorer", "Information retrieval agent for places, weather, and accommodation",
                        "Find tourist attractions", "Get weather information", "Search accommodation options"),
                agent("organizer", "Consolidation agent for creating organized travel options",
                        "Create day-by-day itineraries", "Calculate costs and logistics",
                        "Generate multiple travel options"),
                agent("planner", "Planning agent for final recommendations",
                        "Evaluate and score options", "Rank recommendations", "Provide pros/cons analysis")));

        Map<String, Object> workflow = new LinkedHashMap<>();
        workflow.put("name", "travel_planner");
        workflow.put("description", "Complete travel planning workflow");
        workflow.put("flow", "Explorer -> Organizer -> Planner");
        workflow.put("status", "available");
        body.put("workflow", workflow);
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).body(body);
    }

    private static Map<String, Object> agent(String name, String description, String... capabilities) {
        Map<String, Object> agent = new LinkedHashMap<>();
        agent.put("name", name);
        agent.put("description", description);
        agent.put("status", "available");
        agent.put("capabilities", List.of(capabilities));
        return agent;
    }
}
