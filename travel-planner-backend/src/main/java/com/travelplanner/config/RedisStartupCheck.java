package com.travelplanner.config;

import io.lettuce.core.ClientOptions;
import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisURI;
import io.lettuce.core.SocketOptions;
import io.lettuce.core.api.StatefulRedisConnection;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * Startup connectivity ping, like the Python {@code startup_event}. A failure is logged and never
 * prevents the application from starting.
 */
@Component
public class RedisStartupCheck {

    private static final Logger log = LoggerFactory.getLogger(RedisStartupCheck.class);
    private static final Duration TIMEOUT = Duration.ofSeconds(3);

    private final AppProperties properties;

    public RedisStartupCheck(AppProperties properties) {
        this.properties = properties;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void ping() {
        RedisClient client = null;
        try {
            RedisURI uri = RedisURI.create(properties.redisUrl());
            uri.setTimeout(TIMEOUT);
            client = RedisClient.create(uri);
            client.setOptions(ClientOptions.builder()
                    .socketOptions(SocketOptions.builder().connectTimeout(TIMEOUT).build())
                    .build());
            try (StatefulRedisConnection<String, String> connection = client.connect()) {
                connection.sync().ping();
            }
            log.info("Redis connection established");
        } catch (Exception e) {
            log.error("Startup error: Redis ping failed: {}", e.getMessage());
        } finally {
            if (client != null) {
                client.shutdown();
            }
        }
    }
}
