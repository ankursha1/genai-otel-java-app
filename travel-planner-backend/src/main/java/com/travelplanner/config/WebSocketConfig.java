package com.travelplanner.config;

import com.travelplanner.api.PlanWebSocketHandler;
import com.travelplanner.service.WebSocketManager;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

/** Registers {@code /api/v1/ws/{plan_id}}. Any origin may connect, like with the Python backend. */
@Configuration
@EnableWebSocket
public class WebSocketConfig implements WebSocketConfigurer {

    private final WebSocketManager manager;
    private final AppProperties properties;

    public WebSocketConfig(WebSocketManager manager, AppProperties properties) {
        this.manager = manager;
        this.properties = properties;
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(new PlanWebSocketHandler(manager), properties.apiV1Prefix() + "/ws/*")
                .setAllowedOriginPatterns("*");
    }
}
