package com.travelplanner.config;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import javax.sql.DataSource;

/**
 * DataSource built from the Python-style {@code DATABASE_URL}. Pool sizes follow the SQLAlchemy engine
 * (pool_size=10, max_overflow=20). The pool waits up to 30 s for the database at startup, which makes
 * docker-compose start ordering harmless.
 */
@Configuration
public class DataSourceConfig {

    @Bean(destroyMethod = "close")
    public DataSource dataSource(AppProperties properties) {
        DatabaseUrl url = DatabaseUrl.parse(properties.databaseUrl());
        HikariConfig config = new HikariConfig();
        config.setJdbcUrl(url.jdbcUrl());
        if (url.username() != null) {
            config.setUsername(url.username());
        }
        if (url.password() != null) {
            config.setPassword(url.password());
        }
        // Send String parameters untyped so PostgreSQL can bind them to the native "planstatus" enum
        config.addDataSourceProperty("stringtype", "unspecified");
        config.setMinimumIdle(10);
        config.setMaximumPoolSize(30);
        config.setInitializationFailTimeout(30_000);
        config.setPoolName("travel-planner-db");
        return new HikariDataSource(config);
    }
}
