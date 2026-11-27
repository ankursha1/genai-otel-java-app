package com.travelplanner.agents;

import com.travelplanner.tools.AccommodationTool;
import com.travelplanner.tools.PlacesTool;
import com.travelplanner.tools.WeatherTool;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static com.travelplanner.agents.Data.map;
import static com.travelplanner.agents.Data.mapOf;
import static com.travelplanner.agents.Data.require;

/**
 * Explorer agent: retrieves the destination information (weather and season, places, accommodation).
 * In LLM mode it additionally asks the model for narrative insights ({@code weather_data.llm_insights}).
 *
 * <p>The state is a mutable map shaped like the Python {@code ExplorerState}.
 */
@Component
public class ExplorerAgent {

    public static final String NAME = "Explorer";

    private static final Logger log = LoggerFactory.getLogger(ExplorerAgent.class);

    private final WeatherTool weather;
    private final PlacesTool places;
    private final AccommodationTool accommodation;
    private final LlmClient llm;
    private final boolean useLlm;

    public ExplorerAgent(WeatherTool weather, PlacesTool places, AccommodationTool accommodation, LlmClient llm,
                         @Value("${app.use-llm:false}") boolean useLlm) {
        this.weather = weather;
        this.places = places;
        this.accommodation = accommodation;
        this.llm = llm;
        this.useLlm = useLlm;
        log.info("Explorer Agent initialized (USE_LLM={})", useLlm);
    }

    public String name() {
        return NAME;
    }

    /** Runs the exploration and returns the same (updated) state. Failures mark it incomplete and propagate. */
    public Map<String, Object> explore(Map<String, Object> state) {
        try {
            log.info("Explorer Agent starting exploration for {}", require(state, "location"));

            log.info("Fetching weather information...");
            Map<String, Object> weatherParams = new LinkedHashMap<>();
            weatherParams.put("location", require(state, "location"));
            weatherParams.put("start_date", require(state, "start_date"));
            weatherParams.put("end_date", require(state, "end_date"));
            Map<String, Object> weatherData = weather.execute(weatherParams);
            state.put("weather_data", weatherData);
            state.put("season", weatherData.getOrDefault("season", "unknown"));

            log.info("Finding places to visit...");
            Map<String, Object> placesParams = new LinkedHashMap<>();
            placesParams.put("location", require(state, "location"));
            placesParams.put("season", state.get("season"));
            placesParams.put("preferences", state.getOrDefault("preferences", new ArrayList<>()));
            Map<String, Object> placesData = places.execute(placesParams);
            state.put("places_data", placesData);

            log.info("Finding accommodation options...");
            Map<String, Object> accommodationParams = new LinkedHashMap<>();
            accommodationParams.put("location", require(state, "location"));
            accommodationParams.put("check_in", require(state, "start_date"));
            accommodationParams.put("check_out", require(state, "end_date"));
            accommodationParams.put("budget", require(state, "budget"));
            accommodationParams.put("guests", state.getOrDefault("num_travelers", 2));
            Map<String, Object> accommodationData = accommodation.execute(accommodationParams);
            state.put("accommodation_data", accommodationData);

            if (useLlm) {
                enrichWithLlm(state);
            }

            state.put("exploration_complete", true);
            log.info("Explorer Agent completed exploration for {}", state.get("location"));
            log.info("Found {} places and {} accommodations",
                    placesData.getOrDefault("total_found", 0), accommodationData.getOrDefault("total_found", 0));
            return state;
        } catch (RuntimeException e) {
            log.error("Error in Explorer Agent: {}", e.toString());
            state.put("exploration_complete", false);
            throw e;
        }
    }

    /**
     * Asks the LLM for travel insights about the tool data. The structured data is never replaced; the
     * insights are added under {@code weather_data.llm_insights}. A failure is non-fatal.
     */
    private void enrichWithLlm(Map<String, Object> state) {
        log.info("Explorer: enriching tool data with LLM insights");

        String placeNames = names(Data.listOf(map(state.get("places_data")), "places"));
        String accommodationNames = names(Data.listOf(map(state.get("accommodation_data")), "accommodations"));
        String weatherConditions = String.valueOf(
                mapOf(map(state.get("weather_data")), "forecast").getOrDefault("conditions", "unknown"));
        String season = String.valueOf(state.getOrDefault("season", "unknown"));

        String prompt = "You are a travel expert. A traveler is visiting " + state.get("location") + " "
                + "(" + state.get("start_date") + " to " + state.get("end_date") + ", " + state.get("budget")
                + " budget, " + season + " season).\n"
                + "Weather: " + weatherConditions + ".\n"
                + "Places: " + placeNames + ".\n"
                + "Accommodation: " + accommodationNames + ".\n\n"
                + "Reply with ONLY a JSON object (no markdown, no explanation) with these exact keys:\n"
                + "{\"destination_summary\":\"...\",\"weather_advisory\":\"...\","
                + "\"top_place_highlights\":[\"...\",\"...\",\"...\"],\"accommodation_tip\":\"...\"}";

        try {
            String raw = llm.complete(prompt).strip();
            int start = raw.indexOf('{');
            int end = raw.lastIndexOf('}') + 1;
            if (start == -1 || end == 0) {
                throw new IllegalArgumentException("No JSON object in response");
            }
            Object insights = Data.parseJson(raw.substring(start, end));
            map(state.get("weather_data")).put("llm_insights", insights);
            log.info("Explorer: LLM enrichment complete");
        } catch (RuntimeException e) {
            // A failed enrichment is non-fatal: the tool data is still complete.
            LlmFallback.record(log, NAME, "continuing with tool data only", e);
        }
    }

    private static String names(List<Object> items) {
        return items.stream().map(item -> String.valueOf(map(item).get("name"))).collect(Collectors.joining(", "));
    }

    public Map<String, Object> getSummary(Map<String, Object> state) {
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("agent", NAME);
        summary.put("location", require(state, "location"));
        summary.put("season", state.getOrDefault("season", "unknown"));
        summary.put("places_found", mapOf(state, "places_data").getOrDefault("total_found", 0));
        summary.put("accommodations_found", mapOf(state, "accommodation_data").getOrDefault("total_found", 0));
        summary.put("weather_summary",
                mapOf(mapOf(state, "weather_data"), "forecast").getOrDefault("conditions", "N/A"));
        summary.put("status", Data.isTruthy(state.get("exploration_complete")) ? "complete" : "incomplete");
        return summary;
    }

    /** A2A entry point: builds the state from the input, explores and returns {agent, status, data, summary}. */
    public Map<String, Object> invoke(Map<String, Object> input) {
        log.info("Explorer Agent invoked via A2A with input: {}", input);

        Map<String, Object> state = new LinkedHashMap<>();
        state.put("location", input.getOrDefault("location", ""));
        state.put("start_date", input.getOrDefault("start_date", ""));
        state.put("end_date", input.getOrDefault("end_date", ""));
        state.put("budget", input.getOrDefault("budget", "mid-range"));
        state.put("preferences", input.getOrDefault("preferences", new ArrayList<>()));
        state.put("num_travelers", input.getOrDefault("num_travelers", 2));
        state.put("season", "");
        state.put("places_data", new LinkedHashMap<>());
        state.put("weather_data", new LinkedHashMap<>());
        state.put("accommodation_data", new LinkedHashMap<>());
        state.put("exploration_complete", false);

        Map<String, Object> result = explore(state);

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("places", result.getOrDefault("places_data", new LinkedHashMap<>()));
        data.put("weather", result.getOrDefault("weather_data", new LinkedHashMap<>()));
        data.put("accommodation", result.getOrDefault("accommodation_data", new LinkedHashMap<>()));
        data.put("season", result.getOrDefault("season", "unknown"));

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("agent", NAME);
        response.put("status", Data.isTruthy(result.get("exploration_complete")) ? "success" : "failed");
        response.put("data", data);
        response.put("summary", getSummary(result));
        return response;
    }
}
