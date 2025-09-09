package com.example.dynamicdbconnector.config;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

// monitoring/metrics
@Configuration
public class MonitoringConfig {

    @Bean
    public Counter databaseConnectionCounter(MeterRegistry meterRegistry) {
        return Counter.builder("database.connections.total")
                .description("Total number of database connections attempted")
                .register(meterRegistry);
    }

    @Bean
    public Counter logProcessingCounter(MeterRegistry meterRegistry) {
        return Counter.builder("log.processing.total")
                .description("Total number of logs processed")
                .register(meterRegistry);
    }

    @Bean
    public Timer databaseQueryTimer(MeterRegistry meterRegistry) {
        return Timer.builder("database.query.duration")
                .description("Database query execution time")
                .register(meterRegistry);
    }

    // Actuator-specific health indicators removed to avoid requiring actuator Health API at compile time here.
}
