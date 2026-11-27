package com.travelplanner.agents;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Converts date values inside agent results to ISO strings before they are stored or sent as JSON. It is the
 * {@code serialize_dates} helper of {@code agent_service.py}: the API hands the workflow real date objects
 * and the agents may copy them into their output.
 */
public final class IsoDates {

    private IsoDates() {
    }

    /** Returns a copy of {@code value} in which every date or date-time is its ISO string. */
    public static Object serialize(Object value) {
        if (value instanceof LocalDateTime dateTime) {
            return dateTime.format(DateTimeFormatter.ISO_LOCAL_DATE_TIME);
        }
        if (value instanceof LocalDate date) {
            return date.format(DateTimeFormatter.ISO_LOCAL_DATE);
        }
        if (value instanceof Map<?, ?> map) {
            Map<Object, Object> copy = new LinkedHashMap<>();
            map.forEach((key, item) -> copy.put(key, serialize(item)));
            return copy;
        }
        if (value instanceof List<?> list) {
            List<Object> copy = new ArrayList<>(list.size());
            list.forEach(item -> copy.add(serialize(item)));
            return copy;
        }
        return value;
    }
}
