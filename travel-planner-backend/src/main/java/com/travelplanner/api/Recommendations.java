package com.travelplanner.api;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The {@code Recommendation} response model of backend/app/schemas/travel_plan.py: keeps the keys of the model
 * (in the model's order, with numbers as floats where the model says float) and drops everything else, such as
 * {@code cost_breakdown} and {@code accommodation}. A stored recommendation that does not fit the model makes the
 * endpoint fail with a 500, like in Python.
 *
 * <p>Simplification: numeric strings are not accepted for the numeric fields (pydantic would accept them).
 */
final class Recommendations {

    /** A stored recommendation does not match the model. */
    static final class InvalidRecommendation extends RuntimeException {
        InvalidRecommendation(String message) {
            super(message, null, false, false);
        }
    }

    private Recommendations() {
    }

    static List<Map<String, Object>> project(List<Map<String, Object>> stored) {
        List<Map<String, Object>> result = new ArrayList<>();
        if (stored == null) {
            return result;
        }
        for (Map<String, Object> item : stored) {
            result.add(projectOne(item));
        }
        return result;
    }

    private static Map<String, Object> projectOne(Map<String, Object> item) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("rank", integer(item, "rank"));
        out.put("title", string(item, "title"));
        out.put("summary", string(item, "summary"));
        out.put("total_cost", decimal(item, "total_cost"));
        out.put("duration", integer(item, "duration"));
        out.put("highlights", strings(item, "highlights"));
        out.put("detailed_itinerary", map(item, "detailed_itinerary"));
        out.put("pros", strings(item, "pros"));
        out.put("cons", strings(item, "cons"));
        out.put("score_breakdown", numbers(item, "score_breakdown"));
        out.put("booking_links", item.containsKey("booking_links") ? links(item, "booking_links") : new ArrayList<>());
        return out;
    }

    private static Object required(Map<String, Object> item, String key) {
        Object value = item.get(key);
        if (value == null) {
            throw new InvalidRecommendation(key + " is missing");
        }
        return value;
    }

    private static String string(Map<String, Object> item, String key) {
        if (required(item, key) instanceof String text) {
            return text;
        }
        throw new InvalidRecommendation(key + " is not a string");
    }

    private static Object integer(Map<String, Object> item, String key) {
        Object value = required(item, key);
        if (value instanceof Integer || value instanceof Long || value instanceof BigInteger) {
            return value;
        }
        if (value instanceof Double d && d == Math.rint(d) && !Double.isInfinite(d)) {
            return d.longValue();
        }
        throw new InvalidRecommendation(key + " is not an integer");
    }

    private static double decimal(Map<String, Object> item, String key) {
        if (required(item, key) instanceof Number number) {
            return number.doubleValue();
        }
        throw new InvalidRecommendation(key + " is not a number");
    }

    private static List<String> strings(Map<String, Object> item, String key) {
        if (!(required(item, key) instanceof List<?> list)) {
            throw new InvalidRecommendation(key + " is not a list");
        }
        List<String> out = new ArrayList<>();
        for (Object element : list) {
            if (!(element instanceof String text)) {
                throw new InvalidRecommendation(key + " has an item that is not a string");
            }
            out.add(text);
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Map<String, Object> item, String key) {
        if (required(item, key) instanceof Map<?, ?> map) {
            return (Map<String, Object>) map;
        }
        throw new InvalidRecommendation(key + " is not an object");
    }

    private static Map<String, Object> numbers(Map<String, Object> item, String key) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : map(item, key).entrySet()) {
            if (!(entry.getValue() instanceof Number number)) {
                throw new InvalidRecommendation(key + "." + entry.getKey() + " is not a number");
            }
            out.put(entry.getKey(), number.doubleValue());
        }
        return out;
    }

    private static List<Map<String, String>> links(Map<String, Object> item, String key) {
        if (!(item.get(key) instanceof List<?> list)) {
            throw new InvalidRecommendation(key + " is not a list");
        }
        List<Map<String, String>> out = new ArrayList<>();
        for (Object element : list) {
            if (!(element instanceof Map<?, ?> map)) {
                throw new InvalidRecommendation(key + " has an item that is not an object");
            }
            Map<String, String> link = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (!(entry.getValue() instanceof String text)) {
                    throw new InvalidRecommendation(key + " has a value that is not a string");
                }
                link.put(String.valueOf(entry.getKey()), text);
            }
            out.add(link);
        }
        return out;
    }
}
