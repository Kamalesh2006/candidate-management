package com.example.candidates.dto.event;

import java.time.Instant;

/**
 * Lightweight, PII-free Kafka event published via the Transactional Outbox.
 * Consumers receive only identifiers and metadata, then fetch the exact fields they
 * are authorized to process from the primary store.
 */
public record CandidateLifecycleEvent(
        String eventId,
        CandidateEventType eventType,
        Long candidateId,
        Instant occurredAt,
        String requestId
) {
}
