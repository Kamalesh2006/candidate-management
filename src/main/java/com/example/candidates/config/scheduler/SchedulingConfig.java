package com.example.candidates.config.scheduler;

import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Enables scheduled background tasks (retention purge, idempotency cleanup, and Kafka outbox relay)
 * when either cleanup or Kafka is enabled. Disabled in TEST profile for determinism.
 */
@Configuration
@EnableScheduling
@ConditionalOnExpression("${app.cleanup.enabled:true} || ${app.kafka.enabled:false}")
public class SchedulingConfig {
}
