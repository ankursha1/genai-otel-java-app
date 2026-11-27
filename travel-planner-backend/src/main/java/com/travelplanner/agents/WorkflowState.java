package com.travelplanner.agents;

import org.bsc.langgraph4j.state.AgentState;

import java.util.Map;

/**
 * The state of the travel planning graph. It has the keys of the Python {@code WorkflowState}: the input
 * (location, start_date, end_date, budget, preferences, num_travelers), the explorer outputs (season,
 * places_data, weather_data, accommodation_data, exploration_complete), the organizer outputs
 * (organized_options, organization_complete), the planner outputs (final_recommendations,
 * planning_complete) and the control values current_agent and error.
 *
 * <p>The values are the same plain maps and lists the agents work on. The graph runs with
 * {@code disableCloneState()} so they are shared, not copied, between nodes: the Planner adds
 * {@code score_breakdown} and {@code overall_score} to the organized options in place and that has to be
 * visible in the final state (as in Python).
 */
public class WorkflowState extends AgentState {

    public WorkflowState(Map<String, Object> data) {
        super(data);
    }
}
