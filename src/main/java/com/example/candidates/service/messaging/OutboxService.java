package com.example.candidates.service.messaging;

import com.example.candidates.domain.outbox.OutboxEvent;
import com.example.candidates.dto.event.CandidateEventType;
import com.example.candidates.dto.event.CandidateLifecycleEvent;
import com.example.candidates.repository.outbox.OutboxEventRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

/**
 * Enqueues candidate lifecycle events into {@code outbox_events} inside the caller's
 * active ACID transaction. Runs in sub-millisecond DB time with zero network calls to Kafka,
 * so {@code POST /api/v1/candidates} always responds immediately.
 */
@Service
public class OutboxService {

    private static final String AGGREGATE_CANDIDATE = "CANDIDATE";
    private static final ObjectMapper EVENT_MAPPER = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    private final OutboxEventRepository outboxEventRepository;

    public OutboxService(OutboxEventRepository outboxEventRepository) {
        this.outboxEventRepository = outboxEventRepository;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public OutboxEvent enqueueCandidateEvent(CandidateEventType eventType, Long candidateId, boolean hasResume) {
        String eventId = UUID.randomUUID().toString();
        Instant now = Instant.now();
        String requestId = MDC.get("requestId");

        CandidateLifecycleEvent event = new CandidateLifecycleEvent(
                eventId,
                eventType,
                candidateId,
                hasResume,
                now,
                requestId
        );

        String payload = serialize(event);
        return outboxEventRepository.save(new OutboxEvent(
                eventId,
                AGGREGATE_CANDIDATE,
                candidateId,
                eventType.name(),
                payload,
                now
        ));
    }

    private String serialize(CandidateLifecycleEvent event) {
        try {
            return EVENT_MAPPER.writeValueAsString(event);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize candidate lifecycle event.", ex);
        }
    }
}
