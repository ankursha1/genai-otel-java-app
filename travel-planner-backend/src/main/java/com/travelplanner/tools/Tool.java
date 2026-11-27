package com.travelplanner.tools;

import java.util.Map;

/**
 * An agent tool. Mirrors {@code BaseTool} of the Python backend: a name, a description and an
 * {@code execute} that takes keyword-style parameters and returns a JSON-like map.
 */
public interface Tool {

    String name();

    String description();

    /**
     * Runs the tool. Missing required parameters do not throw: the result is
     * {@code {"error": "Missing required parameters"}}, as in Python.
     */
    Map<String, Object> execute(Map<String, Object> params);
}
