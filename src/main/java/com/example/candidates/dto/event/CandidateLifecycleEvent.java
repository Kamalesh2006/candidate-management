package com.example.candidates.dto.event;

import java.time.Instant;

/**
 * Lightweight, PII-free Kafka event published via the Transactional Outbox.
 * Consumers receive only identifiers and flags, then fetch the exact fields they
 * are authorized to process (resume URL, email, or search projection) from the primary store.
 */
public record CandidateLifecycleEvent(
        String eventId,
        CandidateEventType eventType,
        Long candidateId,
        boolean hasResume,
        Instant occurredAt,
        String requestId
) {
}
