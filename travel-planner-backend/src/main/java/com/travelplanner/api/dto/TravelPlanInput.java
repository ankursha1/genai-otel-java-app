package com.travelplanner.api.dto;

import com.fasterxml.jackson.databind.JsonNode;
import com.travelplanner.api.validation.Fields;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Body of {@code POST /travel-plans} ({@code TravelPlanInput} in backend/app/schemas/travel_plan.py). */
public record TravelPlanInput(String location, LocalDate startDate, LocalDate endDate, int groupSize,
                              String budget, List<String> interests, String pace) {

    /** Checks the body like the pydantic model does, with the same error messages and the same order of errors. */
    public static TravelPlanInput parse(JsonNode body) {
        Fields f = new Fields(body);
        String location = f.string("location", 2, 200);

        LocalDate startDate = f.date("start_date");
        boolean startValid = startDate != null;
        if (startValid && startDate.isBefore(LocalDate.now())) {
            f.valueError("start_date", "start_date must be in the future");
            startValid = false;
        }

        LocalDate endDate = f.date("end_date");
        if (endDate != null && startValid && !endDate.isAfter(startDate)) {
            f.valueError("end_date", "end_date must be after start_date");
        }

        Integer groupSize = f.integer("group_size", 1, 50);
        String budget = f.literal("budget", null, "budget", "mid-range", "luxury");
        List<String> interests = f.stringList("interests");
        String pace = f.literal("pace", "moderate", "relaxed", "moderate", "packed");
        f.throwIfInvalid();
        return new TravelPlanInput(location, startDate, endDate, groupSize, budget, interests, pace);
    }

    /** Same as {@code plan_input.dict()}: the input of the workflow (note: no {@code num_travelers}). */
    public Map<String, Object> toWorkflowInput() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("location", location);
        map.put("start_date", startDate);
        map.put("end_date", endDate);
        map.put("group_size", groupSize);
        map.put("budget", budget);
        map.put("interests", interests);
        map.put("pace", pace);
        return map;
    }
}
