package com.travelplanner.config;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Parsers for the string-encoded settings used by the Python backend. */
public final class ConfigParsers {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private ConfigParsers() {
    }

    /** Accepts a JSON array ({@code ["a","b"]}) or a comma separated list, like the Python validator. */
    public static List<String> parseCorsOrigins(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        String value = raw.trim();
        if (value.startsWith("[")) {
            try {
                return MAPPER.readValue(value, new TypeReference<List<String>>() {
                });
            } catch (Exception e) {
                throw new IllegalArgumentException("CORS_ORIGINS is not a valid JSON array: " + value, e);
            }
        }
        List<String> origins = new ArrayList<>();
        for (String part : value.split(",")) {
            String origin = part.trim();
            if (!origin.isEmpty()) {
                origins.add(origin);
            }
        }
        return origins;
    }

    /**
     * Parses {@code key=value,key2=value2} (OTEL_RESOURCE_ATTRIBUTES, OTEL_EXPORTER_OTLP_HEADERS). Items without
     * {@code =} or with an empty key are ignored; surrounding quotes on values are stripped.
     */
    public static Map<String, String> parseKeyValues(String raw) {
        Map<String, String> result = new LinkedHashMap<>();
        if (raw == null || raw.isBlank()) {
            return result;
        }
        for (String item : raw.split(",")) {
            int idx = item.indexOf('=');
            if (idx < 0) {
                continue;
            }
            String key = item.substring(0, idx).trim();
            if (key.isEmpty()) {
                continue;
            }
            String value = item.substring(idx + 1).trim();
            if (value.length() >= 2 && value.startsWith("\"") && value.endsWith("\"")) {
                value = value.substring(1, value.length() - 1);
            }
            result.put(key, value);
        }
        return result;
    }
}
