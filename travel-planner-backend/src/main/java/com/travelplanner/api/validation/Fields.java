package com.travelplanner.api.validation;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.math.BigInteger;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Reads and checks the fields of a request body object, collecting errors like pydantic 2 does for FastAPI
 * ({@code loc} is {@code ["body", field]}; all fields are checked, in the order the methods are called).
 */
public final class Fields {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final JsonNode object;
    private final List<ValidationError> errors = new ArrayList<>();

    public Fields(JsonNode object) {
        this.object = object;
    }

    public boolean hasErrors() {
        return !errors.isEmpty();
    }

    public List<ValidationError> errors() {
        return errors;
    }

    /** Throws if any check failed. */
    public void throwIfInvalid() {
        if (!errors.isEmpty()) {
            throw new RequestValidationException(errors);
        }
    }

    public void error(String type, List<Object> loc, String msg, JsonNode input, Map<String, Object> ctx) {
        errors.add(new ValidationError(type, loc, msg, input, ctx));
    }

    private List<Object> loc(String field) {
        return List.of("body", field);
    }

    /** The value of the field, or {@code null} when the key is absent (JSON null is a null node). */
    public JsonNode raw(String field) {
        return object.get(field);
    }

    private boolean missing(String field) {
        if (object.has(field)) {
            return false;
        }
        error("missing", loc(field), "Field required", object, null);
        return true;
    }

    // ---------------------------------------------------------------- strings

    /** A required string; {@code max} may be null. Returns null when the check failed. */
    public String string(String field, int min, Integer max) {
        if (missing(field)) {
            return null;
        }
        return checkString(field, object.get(field), min, max);
    }

    /** A string that may be absent or null. */
    public String optionalString(String field, Integer max) {
        JsonNode value = object.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        return checkString(field, value, 0, max);
    }

    private String checkString(String field, JsonNode value, int min, Integer max) {
        if (!value.isTextual()) {
            error("string_type", loc(field), "Input should be a valid string", value, null);
            return null;
        }
        String text = value.asText();
        int length = text.codePointCount(0, text.length());
        if (length < min) {
            error("string_too_short", loc(field),
                    "String should have at least " + min + " character" + (min == 1 ? "" : "s"), value,
                    Map.of("min_length", min));
            return null;
        }
        if (max != null && length > max) {
            error("string_too_long", loc(field),
                    "String should have at most " + max + " character" + (max == 1 ? "" : "s"), value,
                    Map.of("max_length", max));
            return null;
        }
        return text;
    }

    // ---------------------------------------------------------------- integers

    /** A required integer between {@code min} and {@code max} (lax mode: "3", 3.0 and true are accepted). */
    public Integer integer(String field, int min, int max) {
        if (missing(field)) {
            return null;
        }
        JsonNode value = object.get(field);
        BigInteger number;
        try {
            number = PyInts.parse(value);
        } catch (PyInts.IntFailure failure) {
            error(failure.type, loc(field), failure.msg, value, null);
            return null;
        }
        if (number.compareTo(BigInteger.valueOf(min)) < 0) {
            error("greater_than_equal", loc(field), "Input should be greater than or equal to " + min, value,
                    Map.of("ge", min));
            return null;
        }
        if (number.compareTo(BigInteger.valueOf(max)) > 0) {
            error("less_than_equal", loc(field), "Input should be less than or equal to " + max, value,
                    Map.of("le", max));
            return null;
        }
        return number.intValueExact();
    }

    // ---------------------------------------------------------------- literals

    /**
     * One of the given strings. A missing field gives {@code defaultValue}, or a "missing" error when that is null.
     */
    public String literal(String field, String defaultValue, String... options) {
        JsonNode value = object.get(field);
        if (value == null) {
            if (defaultValue != null) {
                return defaultValue;
            }
            missing(field);
            return null;
        }
        if (value.isTextual()) {
            for (String option : options) {
                if (option.equals(value.asText())) {
                    return option;
                }
            }
        }
        List<String> quoted = new ArrayList<>();
        for (String option : options) {
            quoted.add("'" + option + "'");
        }
        String expected = String.join(", ", quoted.subList(0, quoted.size() - 1)) + " or " + quoted.get(quoted.size() - 1);
        error("literal_error", loc(field), "Input should be " + expected, value, Map.of("expected", expected));
        return null;
    }

    // ---------------------------------------------------------------- lists

    /** A list of strings that defaults to empty when the field is absent. */
    public List<String> stringList(String field) {
        JsonNode value = object.get(field);
        if (value == null) {
            return new ArrayList<>();
        }
        if (!value.isArray()) {
            error("list_type", loc(field), "Input should be a valid list", value, null);
            return null;
        }
        List<String> items = new ArrayList<>();
        boolean valid = true;
        for (int i = 0; i < value.size(); i++) {
            JsonNode item = value.get(i);
            if (item.isTextual()) {
                items.add(item.asText());
            } else {
                error("string_type", List.of("body", field, i), "Input should be a valid string", item, null);
                valid = false;
            }
        }
        return valid ? items : null;
    }

    // ---------------------------------------------------------------- objects

    /** A required JSON object as a map ({@code Dict[str, Any]}). */
    public Map<String, Object> dict(String field) {
        if (missing(field)) {
            return null;
        }
        JsonNode value = object.get(field);
        if (!value.isObject()) {
            error("dict_type", loc(field), "Input should be a valid dictionary", value, null);
            return null;
        }
        return toMap(value);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> toMap(JsonNode value) {
        return MAPPER.convertValue(value, LinkedHashMap.class);
    }

    // ---------------------------------------------------------------- dates and emails

    /** A required date. */
    public LocalDate date(String field) {
        if (missing(field)) {
            return null;
        }
        JsonNode value = object.get(field);
        try {
            return PyDates.parse(value);
        } catch (PyDates.DateFailure failure) {
            error(failure.type, loc(field), failure.msg, value, failure.ctx);
            return null;
        }
    }

    /** A required e-mail address; returns the normalised address. */
    public String email(String field) {
        if (missing(field)) {
            return null;
        }
        JsonNode value = object.get(field);
        if (!value.isTextual()) {
            error("string_type", loc(field), "Input should be a valid string", value, null);
            return null;
        }
        try {
            return PyEmail.validate(value.asText());
        } catch (PyEmail.EmailFailure failure) {
            String reason = failure.getMessage();
            error("value_error", loc(field), "value is not a valid email address: " + reason, value,
                    Map.of("reason", reason));
            return null;
        }
    }

    /** Adds a {@code value_error} raised by a custom validator (its {@code ctx.error} is an empty object). */
    public void valueError(String field, String message) {
        error("value_error", loc(field), "Value error, " + message, object.get(field), Map.of("error", Map.of()));
    }
}
