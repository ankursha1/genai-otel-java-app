package com.travelplanner.agents;

import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.trace.Span;
import org.slf4j.Logger;

/**
 * The agents fall back to deterministic mock data when the LLM fails (as the Python backend does).
 * That used to be invisible; here it is logged and marked on the current span so a trace shows that
 * the answer did not come from the model.
 */
final class LlmFallback {

    static final AttributeKey<Boolean> FALLBACK = AttributeKey.booleanKey("travel.llm_fallback");
    static final AttributeKey<String> AGENT = AttributeKey.stringKey("travel.llm_fallback.agent");
    static final AttributeKey<String> REASON = AttributeKey.stringKey("travel.llm_fallback.reason");

    private LlmFallback() {
    }

    /** Records that {@code agent} continues without (a usable) LLM answer. */
    static void record(Logger log, String agent, String action, Exception cause) {
        String reason = cause.getClass().getSimpleName() + ": " + cause.getMessage();
        log.warn("{}: {}, {}", agent, reason, action);
        Span span = Span.current();
        span.setAttribute(FALLBACK, true);
        span.addEvent("llm_fallback", Attributes.of(AGENT, agent, REASON, reason));
    }
}
