package com.travelplanner.tools;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static com.travelplanner.tools.ToolData.deepCopy;
import static com.travelplanner.tools.ToolData.list;
import static com.travelplanner.tools.ToolData.map;

/** Weather information and seasonal recommendations (mock data, port of {@code weather_tool.py}). */
@Component
public class WeatherTool extends AbstractTool {

    public static final String NAME = "weather_info";

    private static final DateTimeFormatter ISO_DATE = DateTimeFormatter.ofPattern("uuuu-M-d")
            .withResolverStyle(ResolverStyle.STRICT);

    private final Map<String, Object> data = ToolData.load("/tools/weather.json");

    public WeatherTool(@Value("${app.tools.simulated-latency:true}") boolean simulateLatency) {
        super(NAME, "Get weather information and seasonal travel recommendations",
                List.of("location", "start_date", "end_date"), simulateLatency ? 300 : 0);
    }

    @Override
    protected Map<String, Object> doExecute(Map<String, Object> params) {
        String location = String.valueOf(params.get("location"));
        Object startDate = params.get("start_date");
        Object endDate = params.get("end_date");

        String season = determineSeason(startDate);
        String locationKey = locationKey(location);

        Map<String, Object> travelPeriod = new LinkedHashMap<>();
        travelPeriod.put("start", startDate);
        travelPeriod.put("end", endDate);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("location", location);
        result.put("season", season);
        result.put("travel_period", travelPeriod);
        result.put("forecast", deepCopy(forecast(locationKey, season)));
        result.put("best_months", deepCopy(bestMonths(locationKey)));
        result.put("activities_recommendation", activityRecommendations(season, locationKey));
        return result;
    }

    /** Accepts ISO date strings ({@code YYYY-MM-DD}) and date objects; anything else counts as January. */
    static String determineSeason(Object dateInput) {
        int month;
        try {
            if (dateInput instanceof String s) {
                month = LocalDate.parse(s, ISO_DATE).getMonthValue();
            } else if (dateInput instanceof LocalDate d) {
                month = d.getMonthValue();
            } else if (dateInput instanceof LocalDateTime dt) {
                month = dt.getMonthValue();
            } else if (dateInput instanceof java.util.Date d) {
                month = d.toInstant().atZone(ZoneOffset.UTC).getMonthValue();
            } else {
                month = 1;
            }
        } catch (RuntimeException e) {
            return "unknown";
        }
        return switch (month) {
            case 12, 1, 2 -> "winter";
            case 3, 4, 5 -> "spring";
            case 6, 7, 8 -> "summer";
            default -> "autumn";
        };
    }

    /** First comma separated part of the location, lower case ("Goa, India" gives "goa"). */
    static String locationKey(String location) {
        return location.toLowerCase(Locale.ROOT).split(",")[0].strip();
    }

    private Map<String, Object> forecast(String locationKey, String season) {
        Map<String, Object> pattern = map(data.get("patterns")).containsKey(locationKey)
                ? map(map(data.get("patterns")).get(locationKey)) : null;
        if (pattern == null) {
            return map(data.get("default_pattern"));
        }
        Object forSeason = pattern.containsKey(season) ? pattern.get(season) : pattern.get("winter");
        return forSeason == null ? new LinkedHashMap<>() : map(forSeason);
    }

    private List<Object> bestMonths(String locationKey) {
        Map<String, Object> best = map(data.get("best_months"));
        return list(best.containsKey(locationKey) ? best.get(locationKey) : data.get("default_best_months"));
    }

    private Map<String, Object> activityRecommendations(String season, String locationKey) {
        Map<String, Object> activities = map(data.get("activities"));
        String group = locationKey.contains("goa") ? "goa" : locationKey.contains("jaipur") ? "jaipur" : "default";
        Map<String, Object> bySeason = map(activities.get(group));

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("recommended", deepCopy(bySeason.containsKey(season)
                ? bySeason.get(season) : data.get("default_activities")));
        result.put("avoid", activitiesToAvoid(season, locationKey));
        return result;
    }

    private List<Object> activitiesToAvoid(String season, String locationKey) {
        Map<String, Object> avoidBySeason = map(data.get("avoid"));
        if (avoidBySeason.containsKey(season)) {
            Map<String, Object> byPlace = map(avoidBySeason.get(season));
            if (locationKey.contains("jaipur")) {
                return deepCopy(list(byPlace.get("jaipur")));
            }
            if (locationKey.contains("goa")) {
                return deepCopy(list(byPlace.get("goa")));
            }
        }
        return new ArrayList<>();
    }
}
