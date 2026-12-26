package com.example.candidates.config.kafka;

import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

/**
 * Declares Kafka topics when {@code app.kafka.enabled=true}.
 * Partitioned by {@code candidateId} so lifecycle events for any single candidate stay strictly ordered.
 */
@Configuration
@ConditionalOnProperty(name = "app.kafka.enabled", havingValue = "true")
public class KafkaTopicConfig {

    public static final String DEFAULT_CANDIDATE_EVENTS_TOPIC = "candidate.events";
    public static final String DEFAULT_CANDIDATE_EVENTS_DLT = "candidate.events.dlt";

    @Bean
    public NewTopic candidateEventsTopic(
            @Value("${app.kafka.topics.candidate-events:" + DEFAULT_CANDIDATE_EVENTS_TOPIC + "}") String topic,
            @Value("${app.kafka.topics.partitions:3}") int partitions,
            @Value("${app.kafka.topics.replicas:1}") int replicas
    ) {
        return TopicBuilder.name(topic)
                .partitions(partitions)
                .replicas(replicas)
                .build();
    }

    @Bean
    public NewTopic candidateEventsDltTopic(
            @Value("${app.kafka.topics.candidate-events-dlt:" + DEFAULT_CANDIDATE_EVENTS_DLT + "}") String dltTopic,
            @Value("${app.kafka.topics.replicas:1}") int replicas
    ) {
        return TopicBuilder.name(dltTopic)
                .partitions(1)
                .replicas(replicas)
                .build();
    }
}
