package com.travelplanner.tools;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.travelplanner.tools.ToolData.deepCopy;
import static com.travelplanner.tools.ToolData.list;
import static com.travelplanner.tools.ToolData.map;

/** Hotels and stays (mock data, port of {@code accommodation_tool.py}). */
@Component
public class AccommodationTool extends AbstractTool {

    public static final String NAME = "accommodation_finder";

    private final Map<String, Object> data = ToolData.load("/tools/accommodations.json");

    public AccommodationTool(@Value("${app.tools.simulated-latency:true}") boolean simulateLatency) {
        super(NAME, "Find hotels and accommodation options based on budget and preferences",
                List.of("location", "check_in", "check_out", "budget"), simulateLatency ? 400 : 0);
    }

    @Override
    protected Map<String, Object> doExecute(Map<String, Object> params) {
        String location = String.valueOf(params.get("location"));
        String budget = String.valueOf(params.get("budget"));
        // "guests" (default 2) is accepted but, as in the Python backend, does not influence the mock data

        List<Object> accommodations = accommodations(location, budget);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("location", location);
        result.put("check_in", params.get("check_in"));
        result.put("check_out", params.get("check_out"));
        result.put("budget_category", params.get("budget"));
        result.put("accommodations", accommodations);
        result.put("total_found", accommodations.size());
        return result;
    }

    private List<Object> accommodations(String location, String budget) {
        String locationKey = WeatherTool.locationKey(location);
        Map<String, Object> destinations = map(data.get("destinations"));
        List<Object> hotels;
        if (locationKey.contains("goa")) {
            hotels = list(destinations.get("goa"));
        } else if (locationKey.contains("jaipur")) {
            hotels = list(destinations.get("jaipur"));
        } else {
            hotels = list(data.get("generic"));
        }

        // Names, ratings, amenities and offers follow the tier; prices use the budget's own price range,
        // falling back to mid-range for unknown budgets (same as the Python implementation).
        String tier = budget.equals("luxury") || budget.equals("mid-range") ? budget : "budget";
        Map<String, Object> ranges = map(data.get("price_ranges"));
        Map<String, Object> range = map(ranges.containsKey(budget)
                ? ranges.get(budget) : ranges.get((String) data.get("default_price_range")));
        int min = ((Number) range.get("min")).intValue();
        int max = ((Number) range.get("max")).intValue();

        List<Object> result = new ArrayList<>();
        for (Object hotelObj : hotels) {
            Map<String, Object> hotel = map(hotelObj);
            Map<String, Object> t = map(map(hotel.get("tiers")).get(tier));

            Map<String, Object> out = new LinkedHashMap<>();
            out.put("name", ((String) t.get("name")).replace("{location}", location));
            out.put("type", t.get("type"));
            out.put("rating", t.get("rating"));
            out.put("reviews_count", t.get("reviews_count"));
            out.put("price_per_night", price(map(t.get("price")), min, max));
            out.put("location_details", t.get("location_details"));
            out.put("distance_from_center", t.get("distance_from_center"));
            out.put("amenities", amenities(tier));
            out.put("room_type", t.get("room_type"));
            out.put("cancellation_policy", hotel.get("cancellation_policy"));
            out.put("availability", "Available");
            out.put("special_offers", Boolean.TRUE.equals(hotel.get("tier_special_offers"))
                    ? deepCopy(list(map(data.get("special_offers")).get(tier))) : new ArrayList<>());
            result.add(out);
        }
        return result;
    }

    private static int price(Map<String, Object> rule, int min, int max) {
        int plus = ((Number) rule.get("plus")).intValue();
        return switch ((String) rule.get("from")) {
            case "min" -> min + plus;
            case "max" -> max + plus;
            case "avg" -> (min + max) / 2 + plus;
            default -> throw new IllegalStateException("Unknown price base " + rule.get("from"));
        };
    }

    private List<Object> amenities(String tier) {
        Map<String, Object> amenities = map(data.get("amenities"));
        List<Object> result = new ArrayList<>(list(amenities.get("base")));
        result.addAll(list(amenities.get(tier)));
        return result;
    }
}
