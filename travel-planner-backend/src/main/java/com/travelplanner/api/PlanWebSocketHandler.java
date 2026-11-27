package com.travelplanner.api;

import com.travelplanner.service.WebSocketManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.io.IOException;
import java.net.URI;

/**
 * {@code /ws/{plan_id}} (port of backend/app/api/v1/endpoints/websocket.py): registers the connection with the
 * {@link WebSocketManager}, answers every text message with {@code pong: <text>} and unregisters on close or error.
 * The optional {@code token} query parameter is ignored, as in Python.
 */
public class PlanWebSocketHandler extends TextWebSocketHandler {

    private static final Logger log = LoggerFactory.getLogger(PlanWebSocketHandler.class);

    private final WebSocketManager manager;

    public PlanWebSocketHandler(WebSocketManager manager) {
        this.manager = manager;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        manager.connect(planId(session), session);
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) throws IOException {
        // the manager sends progress messages from other threads; a session allows one sender at a time
        synchronized (session) {
            session.sendMessage(new TextMessage("pong: " + message.getPayload()));
        }
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) {
        log.error("WebSocket error: {}", exception.getMessage());
        manager.disconnect(planId(session), session);
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        manager.disconnect(planId(session), session);
        log.info("Client disconnected from plan {}", planId(session));
    }

    static String planId(WebSocketSession session) {
        URI uri = session.getUri();
        String path = uri == null ? "" : uri.getPath();
        return path.substring(path.lastIndexOf('/') + 1);
    }
}
