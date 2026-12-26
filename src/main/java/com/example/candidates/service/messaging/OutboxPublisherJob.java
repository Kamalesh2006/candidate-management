package com.example.candidates.service.messaging;

import com.example.candidates.config.kafka.KafkaTopicConfig;
import com.example.candidates.domain.outbox.OutboxEvent;
import com.example.candidates.domain.outbox.OutboxStatus;
import com.example.candidates.dto.event.CandidateLifecycleEvent;
import com.example.candidates.repository.outbox.OutboxEventRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.domain.PageRequest;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Relays pending {@code outbox_events} rows to Kafka in bounded batches.
 * Uses {@code candidateId} as the Kafka message key to preserve per-candidate ordering,
 * applies exponential backoff on transient broker errors, and marks poison rows {@code FAILED}
 * after {@code maxAttempts}.
 */
@Service
@ConditionalOnProperty(name = "app.kafka.enabled", havingValue = "true")
public class OutboxPublisherJob {

    private static final Logger log = LoggerFactory.getLogger(OutboxPublisherJob.class);
    private static final ObjectMapper EVENT_MAPPER = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    private final OutboxEventRepository outboxEventRepository;
    private final KafkaTemplate<String, CandidateLifecycleEvent> kafkaTemplate;
    private final TransactionTemplate transactionTemplate;
    private final String candidateEventsTopic;
    private final int batchSize;
    private final int maxAttempts;
    private final long sendTimeoutSeconds;

    public OutboxPublisherJob(
            OutboxEventRepository outboxEventRepository,
            KafkaTemplate<String, CandidateLifecycleEvent> kafkaTemplate,
            TransactionTemplate transactionTemplate,
            @Value("${app.kafka.topics.candidate-events:" + KafkaTopicConfig.DEFAULT_CANDIDATE_EVENTS_TOPIC + "}") String candidateEventsTopic,
            @Value("${app.kafka.outbox.batch-size:50}") int batchSize,
            @Value("${app.kafka.outbox.max-attempts:5}") int maxAttempts,
            @Value("${app.kafka.outbox.send-timeout-seconds:5}") long sendTimeoutSeconds
    ) {
        this.outboxEventRepository = outboxEventRepository;
        this.kafkaTemplate = kafkaTemplate;
        this.transactionTemplate = transactionTemplate;
        this.candidateEventsTopic = candidateEventsTopic;
        this.batchSize = batchSize;
        this.maxAttempts = maxAttempts;
        this.sendTimeoutSeconds = sendTimeoutSeconds;
    }

    @Scheduled(fixedDelayString = "${app.kafka.outbox.poll-delay-ms:1000}")
    public void runScheduledRelay() {
        publishPendingEvents();
    }

    public int publishPendingEvents() {
        Instant now = Instant.now();
        List<Long> readyIds = transactionTemplate.execute(status ->
                outboxEventRepository.findReadyEvents(OutboxStatus.PENDING, now, PageRequest.of(0, batchSize))
                        .stream()
                        .map(OutboxEvent::getId)
                        .toList()
        );
        if (readyIds == null || readyIds.isEmpty()) {
            return 0;
        }

        int published = 0;
        for (Long id : readyIds) {
            if (publishSingle(id)) {
                published++;
            }
        }
        return published;
    }

    private boolean publishSingle(Long outboxId) {
        OutboxEvent snapshot = transactionTemplate.execute(status ->
                outboxEventRepository.findById(outboxId).orElse(null)
        );
        if (snapshot == null || snapshot.getStatus() != OutboxStatus.PENDING) {
            return false;
        }

        try {
            CandidateLifecycleEvent event = EVENT_MAPPER.readValue(snapshot.getPayload(), CandidateLifecycleEvent.class);
            String partitionKey = String.valueOf(event.candidateId());
            kafkaTemplate.send(candidateEventsTopic, partitionKey, event)
                    .get(sendTimeoutSeconds, TimeUnit.SECONDS);

            transactionTemplate.executeWithoutResult(status ->
                    outboxEventRepository.findById(outboxId).ifPresent(row -> {
                        row.markPublished(Instant.now());
                        outboxEventRepository.save(row);
                    })
            );
            log.debug("OUTBOX_PUBLISHED eventId={} type={} candidateId={}",
                    snapshot.getEventId(), snapshot.getEventType(), snapshot.getAggregateId());
            return true;
        } catch (Exception ex) {
            if (ex instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            transactionTemplate.executeWithoutResult(status ->
                    outboxEventRepository.findById(outboxId).ifPresent(row -> {
                        int nextAttemptNum = row.getAttemptCount() + 1;
                        long backoffSeconds = Math.min(60L, 1L << Math.min(nextAttemptNum, 6));
                        row.recordFailure(ex.getClass().getSimpleName() + ": " + ex.getMessage(),
                                maxAttempts, Instant.now().plus(Duration.ofSeconds(backoffSeconds)));
                        outboxEventRepository.save(row);
                    })
            );
            log.warn("OUTBOX_PUBLISH_FAILED eventId={} type={} candidateId={} reason={}",
                    snapshot.getEventId(), snapshot.getEventType(), snapshot.getAggregateId(),
                    ex.getClass().getSimpleName());
            return false;
        }
    }
}
