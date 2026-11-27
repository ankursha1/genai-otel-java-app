package com.travelplanner.agents;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;

/**
 * Helpers for the dictionary-shaped agent state. The state is deliberately a plain
 * {@code Map<String, Object>} (like the TypedDicts of the Python backend) so it can be serialized
 * unchanged into the JSON columns of the database.
 */
final class Data {

    private static final ObjectMapper STRICT_JSON = new ObjectMapper()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    private static final DateTimeFormatter ISO_DATE = DateTimeFormatter.ofPattern("uuuu-M-d")
            .withResolverStyle(ResolverStyle.STRICT);

    private Data() {
    }

    /** Python {@code d[key]}: a missing key is an error. */
    static Object require(Map<String, Object> state, String key) {
        if (!state.containsKey(key)) {
            throw new NoSuchElementException("'" + key + "'");
        }
        return state.get(key);
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> map(Object value) {
        if (value instanceof Map<?, ?> m) {
            return (Map<String, Object>) m;
        }
        throw new IllegalStateException("Expected an object but got " + describe(value));
    }

    @SuppressWarnings("unchecked")
    static List<Object> list(Object value) {
        if (value instanceof List<?> l) {
            return (List<Object>) l;
        }
        throw new IllegalStateException("Expected a list but got " + describe(value));
    }

    static Map<String, Object> mapOf(Map<String, Object> parent, String key) {
        return map(parent.getOrDefault(key, new LinkedHashMap<>()));
    }

    static List<Object> listOf(Map<String, Object> parent, String key) {
        return list(parent.getOrDefault(key, new ArrayList<>()));
    }

    static Number number(Object value) {
        if (value instanceof Number n) {
            return n;
        }
        throw new IllegalStateException("Expected a number but got " + describe(value));
    }

    static double dbl(Object value) {
        return number(value).doubleValue();
    }

    /** Python truthiness of the values the agents test with {@code or} / {@code if x}. */
    static boolean isTruthy(Object value) {
        if (value == null) {
            return false;
        }
        if (value instanceof Boolean b) {
            return b;
        }
        if (value instanceof Number n) {
            return n.doubleValue() != 0;
        }
        if (value instanceof CharSequence s) {
            return !s.isEmpty();
        }
        if (value instanceof Map<?, ?> m) {
            return !m.isEmpty();
        }
        if (value instanceof List<?> l) {
            return !l.isEmpty();
        }
        return true;
    }

    private static boolean isIntegral(Number n) {
        return n instanceof Integer || n instanceof Long || n instanceof Short || n instanceof Byte;
    }

    private static Number narrow(long value) {
        return value >= Integer.MIN_VALUE && value <= Integer.MAX_VALUE ? (Number) (int) value : (Number) value;
    }

    /** Python {@code a * b}: int stays int, anything with a float becomes float. */
    static Number times(Object a, long b) {
        Number n = number(a);
        return isIntegral(n) ? narrow(Math.multiplyExact(n.longValue(), b)) : (Number) (n.doubleValue() * b);
    }

    /** Python {@code a + b}. */
    static Number plus(Number a, Number b) {
        return isIntegral(a) && isIntegral(b)
                ? narrow(Math.addExact(a.longValue(), b.longValue()))
                : (Number) (a.doubleValue() + b.doubleValue());
    }

    /** Python {@code round(x, 2)}: half-even on the exact binary value. */
    static double round2(double x) {
        if (Double.isNaN(x) || Double.isInfinite(x)) {
            return x;
        }
        return new BigDecimal(x).setScale(2, RoundingMode.HALF_EVEN).doubleValue();
    }

    /** Sort key of {@code options.sort(key=lambda x: x.get(name, 0))}: missing is 0, non-numbers are an error. */
    static double sortKey(Map<String, Object> option, String name) {
        Object value = option.getOrDefault(name, 0);
        if (value instanceof Number n) {
            return n.doubleValue();
        }
        throw new IllegalStateException("'<' not supported for sort key " + name + " of type " + describe(value));
    }

    /** Trip length in days, parsed like {@code datetime.strptime(value, "%Y-%m-%d")} when it is a string. */
    static int durationDays(Object startDate, Object endDate) {
        return (int) ChronoUnit.DAYS.between(toDate(startDate), toDate(endDate));
    }

    private static LocalDate toDate(Object value) {
        if (value instanceof LocalDate d) {
            return d;
        }
        if (value instanceof String s) {
            try {
                return LocalDate.parse(s, ISO_DATE);
            } catch (DateTimeParseException e) {
                throw new IllegalArgumentException("time data '" + s + "' does not match format '%Y-%m-%d'", e);
            }
        }
        throw new IllegalArgumentException("Unsupported date value: " + describe(value));
    }

    /** Parses strict JSON (a single value, nothing after it), like {@code json.loads}. */
    static Object parseJson(String text) {
        try {
            return STRICT_JSON.readValue(text, Object.class);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Invalid JSON: " + e.getOriginalMessage(), e);
        }
    }

    /**
     * Removes the markdown fence the way the Python agents do:
     * {@code raw.split("```")[1]} and then a leading {@code json} label.
     */
    static String stripFences(String raw) {
        if (!raw.startsWith("```")) {
            return raw;
        }
        String[] parts = raw.split("```", -1);
        String inner = parts[1];
        return inner.startsWith("json") ? inner.substring(4) : inner;
    }

    static String describe(Object value) {
        return value == null ? "null" : value.getClass().getSimpleName();
    }
}
