package com.travelplanner.agents;

/**
 * Notified while the workflow runs, once per graph node (agent). The service uses it to write real progress
 * to the database and to the WebSocket instead of the Python service's three fake updates before the run.
 *
 * <p>Both callbacks run on the workflow's own thread (not the caller's), with the caller's trace context
 * active. {@link #nodeStarted} is called before the agent runs, {@link #nodeCompleted} after the agent
 * finished (also when it failed) and before the next one starts. An exception from either aborts the workflow
 * (it is not swallowed like an agent failure).
 */
public interface WorkflowListener {

    /** A listener that ignores everything. */
    WorkflowListener NONE = new WorkflowListener() {
    };

    /** @param agent {@code explorer}, {@code organizer} or {@code planner} */
    default void nodeStarted(String agent) {
    }

    /** @param agent {@code explorer}, {@code organizer} or {@code planner} */
    default void nodeCompleted(String agent) {
    }
}
