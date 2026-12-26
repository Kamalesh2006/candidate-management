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
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Multi-pod safe outbox relay to Kafka.
 *
 * <p>Claims pending rows using {@code FOR UPDATE SKIP LOCKED} and bumps {@code next_attempt_at}
 * by a short lease inside a tiny transaction so:
 * <ul>
 *   <li>Multiple pods never contend on or double-publish the same outbox row.</li>
 *   <li>DB connections are released immediately before waiting on Kafka network acks.</li>
 *   <li>If a pod crashes mid-publish, the lease expires and another pod safely retries.</li>
 * </ul>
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
    private final Duration leaseDuration;

    public OutboxPublisherJob(
            OutboxEventRepository outboxEventRepository,
            KafkaTemplate<String, CandidateLifecycleEvent> kafkaTemplate,
            TransactionTemplate transactionTemplate,
            @Value("${app.kafka.topics.candidate-events:" + KafkaTopicConfig.DEFAULT_CANDIDATE_EVENTS_TOPIC + "}") String candidateEventsTopic,
            @Value("${app.kafka.outbox.batch-size:50}") int batchSize,
            @Value("${app.kafka.outbox.max-attempts:5}") int maxAttempts,
            @Value("${app.kafka.outbox.send-timeout-seconds:5}") long sendTimeoutSeconds,
            @Value("${app.kafka.outbox.lease-duration:30s}") Duration leaseDuration
    ) {
        this.outboxEventRepository = outboxEventRepository;
        this.kafkaTemplate = kafkaTemplate;
        this.transactionTemplate = transactionTemplate;
        this.candidateEventsTopic = candidateEventsTopic;
        this.batchSize = batchSize;
        this.maxAttempts = maxAttempts;
        this.sendTimeoutSeconds = sendTimeoutSeconds;
        this.leaseDuration = leaseDuration;
    }

    @Scheduled(fixedDelayString = "${app.kafka.outbox.poll-delay-ms:1000}")
    public void runScheduledRelay() {
        publishPendingEvents();
    }

    public int publishPendingEvents() {
        List<ClaimedOutboxEvent> claimed = claimBatch();
        if (claimed.isEmpty()) {
            return 0;
        }

        int published = 0;
        for (ClaimedOutboxEvent item : claimed) {
            if (publishSingle(item)) {
                published++;
            }
        }
        return published;
    }

    /**
     * Short transaction: locks ready rows with {@code SKIP LOCKED} and leases them by advancing
     * {@code next_attempt_at}, releasing the DB connection before Kafka I/O begins.
     */
    List<ClaimedOutboxEvent> claimBatch() {
        Instant now = Instant.now();
        Instant leaseExpiry = now.plus(leaseDuration);
        List<ClaimedOutboxEvent> claimed = transactionTemplate.execute(status -> {
            List<OutboxEvent> rows = outboxEventRepository.findReadyEventsForUpdateSkipLocked(now, batchSize);
            for (OutboxEvent row : rows) {
                row.leaseUntil(leaseExpiry);
            }
            outboxEventRepository.saveAll(rows);
            return rows.stream()
                    .map(r -> new ClaimedOutboxEvent(r.getId(), r.getEventId(), r.getEventType(), r.getAggregateId(), r.getPayload()))
                    .toList();
        });
        return claimed != null ? claimed : List.of();
    }

    private boolean publishSingle(ClaimedOutboxEvent item) {
        try {
            CandidateLifecycleEvent event = EVENT_MAPPER.readValue(item.payload(), CandidateLifecycleEvent.class);
            String partitionKey = String.valueOf(event.candidateId());
            kafkaTemplate.send(candidateEventsTopic, partitionKey, event)
                    .get(sendTimeoutSeconds, TimeUnit.SECONDS);

            transactionTemplate.executeWithoutResult(status ->
                    outboxEventRepository.findById(item.id()).ifPresent(row -> {
                        if (row.getStatus() == OutboxStatus.PENDING) {
                            row.markPublished(Instant.now());
                            outboxEventRepository.save(row);
                        }
                    })
            );
            log.debug("OUTBOX_PUBLISHED eventId={} type={} candidateId={}",
                    item.eventId(), item.eventType(), item.aggregateId());
            return true;
        } catch (Exception ex) {
            if (ex instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            transactionTemplate.executeWithoutResult(status ->
                    outboxEventRepository.findById(item.id()).ifPresent(row -> {
                        int nextAttemptNum = row.getAttemptCount() + 1;
                        long backoffSeconds = Math.min(60L, 1L << Math.min(nextAttemptNum, 6));
                        row.recordFailure(ex.getClass().getSimpleName() + ": " + ex.getMessage(),
                                maxAttempts, Instant.now().plus(Duration.ofSeconds(backoffSeconds)));
                        outboxEventRepository.save(row);
                    })
            );
            log.warn("OUTBOX_PUBLISH_FAILED eventId={} type={} candidateId={} reason={}",
                    item.eventId(), item.eventType(), item.aggregateId(),
                    ex.getClass().getSimpleName());
            return false;
        }
    }

    record ClaimedOutboxEvent(Long id, String eventId, String eventType, Long aggregateId, String payload) {
    }
}
