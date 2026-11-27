package com.travelplanner.tools;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static com.travelplanner.tools.ToolData.deepCopy;
import static com.travelplanner.tools.ToolData.list;
import static com.travelplanner.tools.ToolData.map;

/** Tourist attractions and points of interest (mock data, port of {@code places_tool.py}). */
@Component
public class PlacesTool extends AbstractTool {

    public static final String NAME = "places_finder";

    private final Map<String, Object> data = ToolData.load("/tools/places.json");

    public PlacesTool(@Value("${app.tools.simulated-latency:true}") boolean simulateLatency) {
        super(NAME, "Find tourist attractions, landmarks, and points of interest",
                List.of("location", "season"), simulateLatency ? 500 : 0);
    }

    @Override
    protected Map<String, Object> doExecute(Map<String, Object> params) {
        String location = String.valueOf(params.get("location"));
        String season = String.valueOf(params.get("season"));
        // "preferences" is accepted but, as in the Python backend, does not influence the mock data

        List<Object> places = places(location, season);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("location", location);
        result.put("season", season);
        result.put("places", places);
        result.put("total_found", places.size());
        return result;
    }

    private List<Object> places(String location, String season) {
        String lower = location.toLowerCase(Locale.ROOT);
        Map<String, Object> destinations = map(data.get("destinations"));
        List<Object> templates;
        if (lower.contains("goa")) {
            templates = list(destinations.get("goa"));
        } else if (lower.contains("jaipur")) {
            templates = list(destinations.get("jaipur"));
        } else {
            templates = list(data.get("generic"));
        }

        List<Object> places = new ArrayList<>();
        for (Object template : templates) {
            Map<String, Object> place = new LinkedHashMap<>();
            for (Map.Entry<String, Object> entry : map(deepCopy(template)).entrySet()) {
                if (entry.getKey().equals("seasonal_note_type")) {
                    place.put("seasonal_note", seasonalNote((String) entry.getValue(), season));
                } else if (entry.getValue() instanceof String s) {
                    place.put(entry.getKey(), s.replace("{location}", location));
                } else {
                    place.put(entry.getKey(), entry.getValue());
                }
            }
            places.add(place);
        }
        return places;
    }

    private String seasonalNote(String placeType, String season) {
        Map<String, Object> notes = map(data.get("seasonal_notes"));
        if (notes.containsKey(placeType)) {
            Map<String, Object> bySeason = map(notes.get(placeType));
            if (bySeason.containsKey(season)) {
                return (String) bySeason.get(season);
            }
        }
        return (String) data.get("default_seasonal_note");
    }
}
