package com.travelplanner.agents;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.travelplanner.agents.Data.dbl;
import static com.travelplanner.agents.Data.map;
import static com.travelplanner.agents.Data.mapOf;
import static com.travelplanner.agents.Data.require;
import static com.travelplanner.agents.Data.round2;

/**
 * Planner agent: scores the organized options, ranks the best three and adds pros/cons, a
 * "best for" line and booking suggestions. In LLM mode the model ranks the options and the deterministic
 * scoring is the fallback.
 *
 * <p>Like the Python agent, scoring mutates the option maps of the state (it adds
 * {@code score_breakdown} and {@code overall_score}); those options are what gets persisted.
 */
@Component
public class PlannerAgent {

    public static final String NAME = "Planner";

    private static final Logger log = LoggerFactory.getLogger(PlannerAgent.class);

    private final LlmClient llm;
    private final boolean useLlm;

    public PlannerAgent(LlmClient llm, @Value("${app.use-llm:false}") boolean useLlm) {
        this.llm = llm;
        this.useLlm = useLlm;
        log.info("Planner Agent initialized (USE_LLM={})", useLlm);
    }

    public String name() {
        return NAME;
    }

    public Map<String, Object> plan(Map<String, Object> state) {
        try {
            log.info("Planner Agent creating final recommendations for {}", require(state, "location"));

            List<Object> options = Data.listOf(state, "organized_options");
            if (options.isEmpty()) {
                log.warn("No organized options available");
                state.put("planning_complete", false);
                return state;
            }

            List<Object> recommendations = useLlm ? llmPlan(options, state) : mockPlan(options, state);

            state.put("final_recommendations", recommendations);
            state.put("planning_complete", true);
            log.info("Planner Agent created {} final recommendations", recommendations.size());
            return state;
        } catch (RuntimeException e) {
            log.error("Error in Planner Agent: {}", e.toString());
            state.put("planning_complete", false);
            throw e;
        }
    }

    private List<Object> mockPlan(List<Object> organizedOptions, Map<String, Object> state) {
        List<Map<String, Object>> scored = new ArrayList<>();
        for (Object option : organizedOptions) {
            scored.add(evaluateOption(map(option), state));
        }
        scored.sort(Comparator.comparingDouble((Map<String, Object> o) -> dbl(o.get("overall_score"))).reversed());

        List<Object> recommendations = new ArrayList<>();
        int rank = 1;
        for (Map<String, Object> option : scored.subList(0, Math.min(3, scored.size()))) {
            recommendations.add(createRecommendation(option, rank++, state));
        }
        return recommendations;
    }

    private List<Object> llmPlan(List<Object> organizedOptions, Map<String, Object> state) {
        log.info("Planner: ranking options via LLM");

        List<Object> optionsSummary = new ArrayList<>();
        for (Object o : organizedOptions) {
            Map<String, Object> opt = map(o);
            Map<String, Object> summary = new LinkedHashMap<>();
            summary.put("option_id", opt.get("option_id"));
            summary.put("title", opt.get("title"));
            summary.put("total_cost", opt.get("total_cost"));
            summary.put("pace", opt.get("pace"));
            summary.put("highlights", opt.getOrDefault("highlights", new ArrayList<>()));
            summary.put("accommodation", mapOf(opt, "accommodation").get("name"));
            optionsSummary.add(summary);
        }
        Object forecast = mapOf(mapOf(state, "weather_data"), "forecast");

        String prompt = "You are a travel advisor. Rank the following travel plan options for a trip to "
                + require(state, "location") + "\n"
                + "(" + require(state, "start_date") + " to " + require(state, "end_date") + ", "
                + state.getOrDefault("num_travelers", 2) + " travelers, " + require(state, "budget")
                + " budget).\n\n"
                + "Options:\n"
                + PyFormat.dumps(optionsSummary, 2) + "\n\n"
                + "Weather context: " + PyFormat.dumps(forecast, null) + "\n\n"
                + "Return a JSON array of exactly " + Math.min(3, organizedOptions.size())
                + " ranked recommendation objects.\n"
                + "Each object must have:\n"
                + "- \"rank\": integer starting at 1 (1 = best)\n"
                + "- \"option_id\": the option_id from the input\n"
                + "- \"title\": the option title\n"
                + "- \"summary\": one sentence explaining why this option suits this trip\n"
                + "- \"total_cost\": integer cost in INR\n"
                + "- \"highlights\": list of 3 strings\n"
                + "- \"pros\": list of 2-3 strings\n"
                + "- \"cons\": list of 1-2 strings\n"
                + "- \"best_for\": string describing ideal traveler type\n"
                + "- \"overall_score\": float 0-1\n\n"
                + "Respond with only the raw JSON array, no markdown fences.";

        try {
            String raw = Data.stripFences(llm.complete(prompt).strip());
            Object parsed = Data.parseJson(raw);
            if (parsed instanceof List<?> list && !list.isEmpty()) {
                Map<Object, Map<String, Object>> byId = new HashMap<>();
                for (Object o : organizedOptions) {
                    Map<String, Object> opt = map(o);
                    byId.put(hashable(opt.get("option_id")), opt);
                }
                List<Object> recommendations = new ArrayList<>();
                for (Object element : list) {
                    Map<String, Object> rec = map(element);
                    Map<String, Object> original = byId.getOrDefault(hashable(rec.get("option_id")),
                            new LinkedHashMap<>());
                    rec.putIfAbsent("cost_breakdown", original.getOrDefault("cost_breakdown", new LinkedHashMap<>()));
                    rec.putIfAbsent("accommodation", original.getOrDefault("accommodation", new LinkedHashMap<>()));
                    rec.putIfAbsent("detailed_itinerary", original.getOrDefault("itinerary", new LinkedHashMap<>()));
                    rec.putIfAbsent("score_breakdown", new LinkedHashMap<>());
                    rec.putIfAbsent("pace", original.getOrDefault("pace", "moderate"));
                    rec.putIfAbsent("duration", original.getOrDefault("duration", 0));
                    rec.putIfAbsent("booking_suggestions", new ArrayList<>());
                    recommendations.add(rec);
                }
                log.info("Planner: LLM returned {} ranked recommendations", recommendations.size());
                return recommendations;
            }
            throw new IllegalArgumentException("LLM returned empty or non-list response");
        } catch (RuntimeException e) {
            LlmFallback.record(log, NAME, "falling back to mock scoring", e);
            return mockPlan(organizedOptions, state);
        }
    }

    /** Python dict keys must be hashable: an object or list as option_id is an error. */
    private static Object hashable(Object key) {
        if (key instanceof Map<?, ?> || key instanceof List<?>) {
            throw new IllegalArgumentException("unhashable type: " + Data.describe(key));
        }
        return key;
    }

    private Map<String, Object> evaluateOption(Map<String, Object> option, Map<String, Object> state) {
        double costScore = costScore(dbl(require(option, "total_cost")), String.valueOf(require(state, "budget")));
        double experienceScore = experienceScore(option);
        double convenienceScore = convenienceScore(option);
        double uniquenessScore = uniquenessScore(option);
        double weatherCompatibility = weatherCompatibility(state);

        double overall = costScore * 0.25
                + experienceScore * 0.30
                + convenienceScore * 0.20
                + uniquenessScore * 0.15
                + weatherCompatibility * 0.10;

        Map<String, Object> breakdown = new LinkedHashMap<>();
        breakdown.put("cost", round2(costScore));
        breakdown.put("experience", round2(experienceScore));
        breakdown.put("convenience", round2(convenienceScore));
        breakdown.put("uniqueness", round2(uniquenessScore));
        breakdown.put("weather_compatibility", round2(weatherCompatibility));
        option.put("score_breakdown", breakdown);
        option.put("overall_score", round2(overall));
        return option;
    }

    private static double costScore(double totalCost, String budget) {
        double optimal = switch (budget) {
            case "budget" -> 25000;
            case "luxury" -> 120000;
            default -> 50000;   // "mid-range" and every unknown budget
        };
        if (totalCost <= optimal) {
            return 0.9 + (totalCost / optimal) * 0.1;
        }
        double deviation = (totalCost - optimal) / optimal;
        return Math.max(0.5, 1.0 - deviation * 0.5);
    }

    private static double experienceScore(Map<String, Object> option) {
        double rating = dbl(mapOf(option, "accommodation").getOrDefault("rating", 4.0));
        double baseScore = rating / 5.0;
        double highlightsBonus = Data.listOf(option, "highlights").size() * 0.05;
        double feasibility = dbl(option.getOrDefault("feasibility_score", 0.8));
        return Math.min(1.0, baseScore + highlightsBonus) * feasibility;
    }

    private static double convenienceScore(Map<String, Object> option) {
        Object pace = option.getOrDefault("pace", "moderate");
        double baseScore = switch (String.valueOf(pace)) {
            case "relaxed" -> 0.95;
            case "moderate" -> 0.90;
            case "packed" -> 0.75;
            default -> 0.85;
        };

        Object distance = mapOf(option, "accommodation").getOrDefault("distance_from_center", "5 km");
        double distanceKm = Data.isTruthy(distance)
                ? Double.parseDouble(String.valueOf(distance).strip().split("\\s+")[0]) : 5.0;
        double distanceFactor = Math.max(0.7, 1.0 - (distanceKm / 20));
        return baseScore * distanceFactor;
    }

    private static double uniquenessScore(Map<String, Object> option) {
        return switch (String.valueOf(option.getOrDefault("option_id", ""))) {
            case "experience" -> 0.95;
            case "balanced" -> 0.85;
            case "budget" -> 0.80;
            default -> 0.85;
        };
    }

    private static double weatherCompatibility(Map<String, Object> state) {
        Object rainfall = mapOf(mapOf(state, "weather_data"), "forecast").getOrDefault("rainfall_probability", "20%");
        double rainfallPct = Double.parseDouble(String.valueOf(rainfall).replaceAll("%+$", ""));
        if (rainfallPct < 20) {
            return 1.0;
        } else if (rainfallPct < 40) {
            return 0.85;
        } else if (rainfallPct < 60) {
            return 0.70;
        }
        return 0.60;
    }

    private Map<String, Object> createRecommendation(Map<String, Object> option, int rank,
                                                     Map<String, Object> state) {
        int duration = Data.durationDays(require(state, "start_date"), require(state, "end_date"));
        List<List<Object>> prosCons = prosCons(option, state);

        Map<String, Object> rec = new LinkedHashMap<>();
        rec.put("rank", rank);
        rec.put("title", option.getOrDefault("title", "Option " + rank));
        rec.put("summary", option.getOrDefault("description", ""));
        rec.put("total_cost", option.getOrDefault("total_cost", 0));
        rec.put("cost_breakdown", option.getOrDefault("cost_breakdown", new LinkedHashMap<>()));
        rec.put("duration", duration);
        rec.put("accommodation", option.getOrDefault("accommodation", new LinkedHashMap<>()));
        rec.put("detailed_itinerary", option.getOrDefault("itinerary", new LinkedHashMap<>()));
        rec.put("highlights", option.getOrDefault("highlights", new ArrayList<>()));
        rec.put("pros", prosCons.get(0));
        rec.put("cons", prosCons.get(1));
        rec.put("score_breakdown", option.getOrDefault("score_breakdown", new LinkedHashMap<>()));
        rec.put("overall_score", option.getOrDefault("overall_score", 0));
        rec.put("pace", option.getOrDefault("pace", "moderate"));
        rec.put("best_for", bestFor(option));
        rec.put("booking_suggestions", bookingSuggestions(option, state));
        return rec;
    }

    /** Returns {pros, cons}. */
    private static List<List<Object>> prosCons(Map<String, Object> option, Map<String, Object> state) {
        List<Object> pros = new ArrayList<>();
        List<Object> cons = new ArrayList<>();

        Object budget = state.getOrDefault("budget", "mid-range");
        double cost = dbl(option.getOrDefault("total_cost", 0));

        if ("budget".equals(budget) && cost < 40000) {
            pros.add("Excellent value for money");
        } else if ("luxury".equals(budget) && cost > 80000) {
            pros.add("Premium experience with top-tier services");
        }

        double weatherScore = dbl(mapOf(option, "score_breakdown").getOrDefault("weather_compatibility", 0));
        if (weatherScore > 0.9) {
            pros.add("Perfect weather conditions for travel");
        } else if (weatherScore < 0.7) {
            cons.add("Weather may affect some outdoor activities");
        }

        Object pace = option.getOrDefault("pace", "moderate");
        if ("relaxed".equals(pace)) {
            pros.add("Relaxed pace with plenty of free time");
        } else if ("packed".equals(pace)) {
            pros.add("Action-packed itinerary covering many attractions");
            cons.add("Fast-paced schedule may be tiring");
        }

        double rating = dbl(mapOf(option, "accommodation").getOrDefault("rating", 0));
        if (rating >= 4.5) {
            pros.add("Highly-rated accommodation");
        }

        double experienceScore = dbl(mapOf(option, "score_breakdown").getOrDefault("experience", 0));
        if (experienceScore > 0.9) {
            pros.add("Exceptional experiences and activities");
        }

        if (pros.size() < 3) {
            List<Object> highlights = Data.listOf(option, "highlights");
            pros.addAll(highlights.subList(0, Math.min(3 - pros.size(), highlights.size())));
        }

        if (cons.isEmpty()) {
            cons.add(cost > 70000 ? "Higher budget required" : "Popular season - advance booking recommended");
        }

        return List.of(new ArrayList<>(pros.subList(0, Math.min(5, pros.size()))),
                new ArrayList<>(cons.subList(0, Math.min(3, cons.size()))));
    }

    private static String bestFor(Map<String, Object> option) {
        String optionId = String.valueOf(option.getOrDefault("option_id", ""));
        Object pace = option.getOrDefault("pace", "moderate");
        if (optionId.equals("budget")) {
            return "Budget travelers and backpackers";
        } else if (optionId.equals("experience")) {
            return "Luxury travelers seeking premium experiences";
        } else if ("relaxed".equals(pace)) {
            return "Families and leisure travelers";
        } else if ("packed".equals(pace)) {
            return "Adventure seekers and first-time visitors";
        }
        return "All types of travelers";
    }

    private static List<Object> bookingSuggestions(Map<String, Object> option, Map<String, Object> state) {
        List<Object> suggestions = new ArrayList<>();

        Map<String, Object> accommodation = mapOf(option, "accommodation");
        if (!accommodation.isEmpty()) {
            suggestions.add(suggestion("accommodation", accommodation.getOrDefault("name", ""),
                    "Booking.com / MakeMyTrip", "high", "Book early for best rates"));
        }
        suggestions.add(suggestion("transport", "Travel to " + require(state, "location"),
                "MakeMyTrip / Goibibo", "high", "Compare flight and train options"));
        suggestions.add(suggestion("activities", "Popular attractions",
                "GetYourGuide / Viator", "medium", "Pre-book skip-the-line tickets"));
        return suggestions;
    }

    private static Map<String, Object> suggestion(String type, Object name, String platform, String priority,
                                                  String note) {
        Map<String, Object> s = new LinkedHashMap<>();
        s.put("type", type);
        s.put("name", name);
        s.put("platform", platform);
        s.put("priority", priority);
        s.put("note", note);
        return s;
    }

    public Map<String, Object> getSummary(Map<String, Object> state) {
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("agent", NAME);
        summary.put("recommendations_created", Data.listOf(state, "final_recommendations").size());
        summary.put("status", Data.isTruthy(state.get("planning_complete")) ? "complete" : "incomplete");
        return summary;
    }

    /** A2A entry point: {agent, status, data: {recommendations}, summary}. */
    public Map<String, Object> invoke(Map<String, Object> input) {
        log.info("Planner Agent invoked via A2A");

        Map<String, Object> state = new LinkedHashMap<>();
        state.put("location", input.getOrDefault("location", ""));
        state.put("start_date", input.getOrDefault("start_date", ""));
        state.put("end_date", input.getOrDefault("end_date", ""));
        state.put("budget", input.getOrDefault("budget", "mid-range"));
        state.put("num_travelers", input.getOrDefault("num_travelers", 2));
        state.put("season", input.getOrDefault("season", ""));
        state.put("weather_data", input.getOrDefault("weather_data", new LinkedHashMap<>()));
        state.put("organized_options", input.getOrDefault("organized_options", new ArrayList<>()));
        state.put("final_recommendations", new ArrayList<>());
        state.put("planning_complete", false);

        Map<String, Object> result = plan(state);

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("recommendations", result.getOrDefault("final_recommendations", new ArrayList<>()));

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("agent", NAME);
        response.put("status", Data.isTruthy(result.get("planning_complete")) ? "success" : "failed");
        response.put("data", data);
        response.put("summary", getSummary(result));
        return response;
    }
}
