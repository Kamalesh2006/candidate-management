package com.example.candidates.config.scheduler;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Enables scheduled background tasks (e.g., archived candidate retention purge)
 * only when app.cleanup.enabled=true. Disabled in TEST profile for determinism.
 */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "app.cleanup.enabled", havingValue = "true", matchIfMissing = true)
public class SchedulingConfig {
}
