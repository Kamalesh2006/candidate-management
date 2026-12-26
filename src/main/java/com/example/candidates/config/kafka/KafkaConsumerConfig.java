package com.example.candidates.config.kafka;

import com.example.candidates.dto.event.CandidateLifecycleEvent;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.annotation.EnableKafka;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.core.ProducerFactory;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.support.serializer.ErrorHandlingDeserializer;
import org.springframework.kafka.support.serializer.JsonDeserializer;
import org.springframework.kafka.support.serializer.JsonSerializer;
import org.springframework.util.backoff.FixedBackOff;

import java.util.HashMap;
import java.util.Map;

/**
 * Configures clean JSON Kafka serialization (no Java type headers), idempotent producers,
 * and automatic retry -> dead-letter topic ({@code candidate.events.dlt}) recovery so a single
 * failing side effect never blocks its partition.
 */
@Configuration
@EnableKafka
@ConditionalOnProperty(name = "app.kafka.enabled", havingValue = "true")
public class KafkaConsumerConfig {

    @Bean
    public ProducerFactory<String, CandidateLifecycleEvent> candidateEventProducerFactory(
            @Value("${spring.kafka.bootstrap-servers:localhost:9092}") String bootstrapServers
    ) {
        Map<String, Object> props = new HashMap<>();
        props.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers);
        props.put(ProducerConfig.ACKS_CONFIG, "all");
        props.put(ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, true);
        props.put(ProducerConfig.RETRIES_CONFIG, 3);
        props.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class);

        JsonSerializer<CandidateLifecycleEvent> valueSerializer = new JsonSerializer<>(kafkaObjectMapper());
        valueSerializer.setAddTypeInfo(false);
        return new DefaultKafkaProducerFactory<>(props, new StringSerializer(), valueSerializer);
    }

    @Bean
    public KafkaTemplate<String, CandidateLifecycleEvent> candidateEventKafkaTemplate(
            ProducerFactory<String, CandidateLifecycleEvent> candidateEventProducerFactory
    ) {
        return new KafkaTemplate<>(candidateEventProducerFactory);
    }

    @Bean
    public ConsumerFactory<String, CandidateLifecycleEvent> candidateEventConsumerFactory(
            @Value("${spring.kafka.bootstrap-servers:localhost:9092}") String bootstrapServers
    ) {
        Map<String, Object> props = new HashMap<>();
        props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers);
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        props.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false);
        props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);

        JsonDeserializer<CandidateLifecycleEvent> jsonDeserializer =
                new JsonDeserializer<>(CandidateLifecycleEvent.class, kafkaObjectMapper(), false);
        ErrorHandlingDeserializer<CandidateLifecycleEvent> valueDeserializer =
                new ErrorHandlingDeserializer<>(jsonDeserializer);

        return new DefaultKafkaConsumerFactory<>(props, new StringDeserializer(), valueDeserializer);
    }

    @Bean
    public DefaultErrorHandler candidateKafkaErrorHandler(
            KafkaTemplate<String, CandidateLifecycleEvent> candidateEventKafkaTemplate,
            @Value("${app.kafka.topics.candidate-events-dlt:" + KafkaTopicConfig.DEFAULT_CANDIDATE_EVENTS_DLT + "}") String dltTopic,
            @Value("${app.kafka.consumer.retry-backoff-ms:500}") long retryBackoffMs,
            @Value("${app.kafka.consumer.max-retries:2}") long maxRetries
    ) {
        DeadLetterPublishingRecoverer recoverer = new DeadLetterPublishingRecoverer(
                candidateEventKafkaTemplate,
                (record, ex) -> new TopicPartition(dltTopic, 0)
        );
        return new DefaultErrorHandler(recoverer, new FixedBackOff(retryBackoffMs, maxRetries));
    }

    @Bean
    public ConcurrentKafkaListenerContainerFactory<String, CandidateLifecycleEvent> candidateEventListenerFactory(
            ConsumerFactory<String, CandidateLifecycleEvent> candidateEventConsumerFactory,
            DefaultErrorHandler candidateKafkaErrorHandler
    ) {
        ConcurrentKafkaListenerContainerFactory<String, CandidateLifecycleEvent> factory =
                new ConcurrentKafkaListenerContainerFactory<>();
        factory.setConsumerFactory(candidateEventConsumerFactory);
        factory.setCommonErrorHandler(candidateKafkaErrorHandler);
        return factory;
    }

    private static ObjectMapper kafkaObjectMapper() {
        return new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    }
}
