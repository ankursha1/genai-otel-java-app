package com.travelplanner.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * The WebSocket connections per travel plan, and the messages sent to them (port of
 * {@code backend/app/services/websocket_service.py}). One shared singleton, like the module-level
 * {@code ws_manager} in Python.
 *
 * <p>Messages are {@code {type, payload}} with type {@code progress}, {@code complete} or {@code error}.
 * A failing client never disturbs the workflow: a send error is logged and that client is dropped.
 */
@Component
public class WebSocketManager {

    private static final Logger log = LoggerFactory.getLogger(WebSocketManager.class);

    private final ObjectMapper objectMapper;
    private final Map<String, List<WebSocketSession>> connections = new ConcurrentHashMap<>();

    public WebSocketManager(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    /** Registers an already accepted session for the plan. */
    public void connect(String planId, WebSocketSession session) {
        int total = connections.compute(planId, (id, sessions) -> {
            List<WebSocketSession> updated = sessions != null ? sessions : new CopyOnWriteArrayList<>();
            updated.add(session);
            return updated;
        }).size();
        log.info("Client connected to plan {}. Total connections: {}", planId, total);
    }

    public void disconnect(String planId, WebSocketSession session) {
        // compute() is atomic, so a concurrent connect() can not be lost when the last session leaves.
        connections.computeIfPresent(planId, (id, sessions) -> {
            sessions.remove(session);
            return sessions.isEmpty() ? null : sessions;
        });
        log.info("Client disconnected from plan {}", planId);
    }

    /** Number of open registrations for the plan (used by the tests). */
    public int connectionCount(String planId) {
        List<WebSocketSession> sessions = connections.get(planId);
        return sessions == null ? 0 : sessions.size();
    }

    public void broadcastToPlan(String planId, Map<String, Object> message) {
        List<WebSocketSession> sessions = connections.get(planId);
        if (sessions == null) {
            return;
        }
        TextMessage text;
        try {
            text = new TextMessage(objectMapper.writeValueAsString(message));
        } catch (JsonProcessingException e) {
            log.error("Cannot serialize WebSocket message for plan {}: {}", planId, e.getMessage());
            return;
        }
        for (WebSocketSession session : sessions) {
            try {
                // A session allows only one sender at a time.
                synchronized (session) {
                    session.sendMessage(text);
                }
            } catch (Exception e) {
                log.error("Error broadcasting to client: {}", e.getMessage());
                disconnect(planId, session);
            }
        }
    }

    public void sendProgressUpdate(String planId, String agent, int progress, String message) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("current_agent", agent);
        payload.put("progress", progress);
        payload.put("message", message);
        broadcastToPlan(planId, envelope("progress", payload));
    }

    public void sendCompletion(String planId, List<?> recommendations) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("recommendations", recommendations);
        broadcastToPlan(planId, envelope("complete", payload));
    }

    public void sendError(String planId, String errorMessage) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("message", errorMessage);
        broadcastToPlan(planId, envelope("error", payload));
    }

    private static Map<String, Object> envelope(String type, Map<String, Object> payload) {
        Map<String, Object> message = new LinkedHashMap<>();
        message.put("type", type);
        message.put("payload", payload);
        return message;
    }
}
