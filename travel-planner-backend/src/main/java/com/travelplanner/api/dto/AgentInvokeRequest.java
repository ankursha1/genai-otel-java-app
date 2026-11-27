package com.travelplanner.api.dto;

import com.fasterxml.jackson.databind.JsonNode;
import com.travelplanner.api.validation.Fields;

import java.util.Map;

/** Body of {@code POST /agents/invoke} ({@code AgentInvokeRequest} in backend/app/api/v1/endpoints/agents.py). */
public record AgentInvokeRequest(String agentName, Map<String, Object> inputData) {

    public static AgentInvokeRequest parse(JsonNode body) {
        Fields f = new Fields(body);
        String agentName = f.string("agent_name", 0, null);
        Map<String, Object> inputData = f.dict("input_data");
        f.throwIfInvalid();
        return new AgentInvokeRequest(agentName, inputData);
    }
}
