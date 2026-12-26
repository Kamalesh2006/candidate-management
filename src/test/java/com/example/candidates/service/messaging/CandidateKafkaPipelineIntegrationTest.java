package com.example.candidates.service.messaging;

import com.example.candidates.domain.outbox.OutboxEvent;
import com.example.candidates.domain.outbox.OutboxStatus;
import com.example.candidates.dto.event.CandidateEventType;
import com.example.candidates.dto.event.CandidateLifecycleEvent;
import com.example.candidates.repository.outbox.OutboxEventRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.support.serializer.JsonDeserializer;
import org.springframework.kafka.test.EmbeddedKafkaBroker;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.kafka.test.utils.KafkaTestUtils;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * End-to-end verification using a real embedded Kafka broker:
 * POST /api/v1/candidates -> outbox_events (same ACID tx, zero PII)
 * -> OutboxPublisherJob -> Kafka topic candidate.events -> consumer group receives event.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@EmbeddedKafka(
        partitions = 3,
        topics = {"candidate.events", "candidate.events.dlt"}
)
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:kafka_pipeline_test_db;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "app.cache.key-prefix=candidate-mgmt-kafka-test:",
        "app.kafka.enabled=true",
        "app.kafka.outbox.poll-delay-ms=3600000",
        "spring.kafka.bootstrap-servers=${spring.embedded.kafka.brokers}"
})
class CandidateKafkaPipelineIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    @Autowired
    private OutboxPublisherJob outboxPublisherJob;

    @Autowired
    private EmbeddedKafkaBroker embeddedKafkaBroker;

    @Test
    @WithMockUser(username = "hr", roles = "HR")
    void createWritesPiiFreeOutboxEventAndRelaysToKafka() throws Exception {
        String email = "kafka-" + UUID.randomUUID() + "@example.com";
        String resumeUrl = "https://example.com/resumes/secret-candidate.pdf";

        MvcResult created = mockMvc.perform(post("/api/v1/candidates")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "firstName": "Kafka",
                                  "lastName": "Tester",
                                  "email": "%s",
                                  "yearsExperience": 6.0,
                                  "resumeUrl": "%s",
                                  "skills": ["Java", "Kafka"]
                                }
                                """.formatted(email, resumeUrl)))
                .andExpect(status().isCreated())
                .andReturn();

        long candidateId = objectMapper.readTree(created.getResponse().getContentAsString()).get("id").asLong();

        // 1. Outbox row persisted atomically with zero PII in payload.
        List<OutboxEvent> rows = outboxEventRepository.findByAggregateIdOrderByIdAsc(candidateId);
        assertThat(rows).hasSize(1);
        OutboxEvent outbox = rows.get(0);
        assertThat(outbox.getStatus()).isEqualTo(OutboxStatus.PENDING);
        assertThat(outbox.getEventType()).isEqualTo(CandidateEventType.CANDIDATE_CREATED.name());
        assertThat(outbox.getPayload())
                .doesNotContain(email)
                .doesNotContain("Kafka")
                .doesNotContain("Tester")
                .doesNotContain(resumeUrl)
                .contains("\"candidateId\":" + candidateId);

        // 2. Relay pending outbox event to real embedded Kafka broker.
        int published = outboxPublisherJob.publishPendingEvents();
        assertThat(published).isEqualTo(1);

        OutboxEvent afterPublish = outboxEventRepository.findById(outbox.getId()).orElseThrow();
        assertThat(afterPublish.getStatus()).isEqualTo(OutboxStatus.PUBLISHED);
        assertThat(afterPublish.getPublishedAt()).isNotNull();

        // 3. Independent test consumer receives clean JSON event keyed by candidateId.
        Map<String, Object> consumerProps = KafkaTestUtils.consumerProps(
                "verify-group-" + UUID.randomUUID(), "true", embeddedKafkaBroker
        );
        consumerProps.put("auto.offset.reset", "earliest");
        JsonDeserializer<CandidateLifecycleEvent> valueDeserializer =
                new JsonDeserializer<>(CandidateLifecycleEvent.class, objectMapper, false);
        try (var consumer = new DefaultKafkaConsumerFactory<>(
                consumerProps, new StringDeserializer(), valueDeserializer).createConsumer()) {
            embeddedKafkaBroker.consumeFromAnEmbeddedTopic(consumer, "candidate.events");
            ConsumerRecord<String, CandidateLifecycleEvent> record =
                    KafkaTestUtils.getSingleRecord(consumer, "candidate.events", Duration.ofSeconds(10));

            assertThat(record.key()).isEqualTo(String.valueOf(candidateId));
            assertThat(record.value().eventId()).isEqualTo(outbox.getEventId());
            assertThat(record.value().eventType()).isEqualTo(CandidateEventType.CANDIDATE_CREATED);
            assertThat(record.value().candidateId()).isEqualTo(candidateId);
        }
    }

    @Test
    @WithMockUser(username = "hr", roles = "HR")
    void failedCreateDoesNotPersistOrPublishOutboxEvent() throws Exception {
        long before = outboxEventRepository.count();

        mockMvc.perform(post("/api/v1/candidates")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "firstName": "Fail",
                                  "lastName": "Case",
                                  "email": "kafka-fail-%s@example.com",
                                  "yearsExperience": 2.0,
                                  "currentDepartmentCode": "NO_SUCH_DEPT",
                                  "skills": ["Java"]
                                }
                                """.formatted(UUID.randomUUID())))
                .andExpect(status().isNotFound());

        assertThat(outboxEventRepository.count()).isEqualTo(before);
    }
}
