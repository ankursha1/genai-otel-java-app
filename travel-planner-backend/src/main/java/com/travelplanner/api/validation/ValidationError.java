package com.travelplanner.api.validation;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * One entry of the {@code detail} list of a 422 response, shaped like the errors of FastAPI with pydantic 2
 * (without the {@code url} key, which FastAPI leaves out).
 *
 * @param type  the pydantic error type, for example {@code string_too_short}
 * @param loc   the location, for example {@code ["body", "location"]} (strings and integers)
 * @param msg   the message
 * @param input the value that was rejected ({@code null} for JSON null)
 * @param ctx   extra values of the error; left out of the response when {@code null} or empty
 */
public record ValidationError(String type, List<Object> loc, String msg, JsonNode input, Map<String, Object> ctx) {

    public Map<String, Object> toMap() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("type", type);
        map.put("loc", loc);
        map.put("msg", msg);
        map.put("input", input);
        if (ctx != null && !ctx.isEmpty()) {
            map.put("ctx", ctx);
        }
        return map;
    }
}
