package com.travelplanner.agents;

/** The single LLM capability the agents need: send one prompt, get the text of the reply. */
public interface LlmClient {

    /** Sends the prompt as one user message and returns the reply text (never null). */
    String complete(String prompt);
}
