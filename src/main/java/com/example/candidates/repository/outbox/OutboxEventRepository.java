package com.example.candidates.repository.outbox;

import com.example.candidates.domain.outbox.OutboxEvent;
import com.example.candidates.domain.outbox.OutboxStatus;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;

public interface OutboxEventRepository extends JpaRepository<OutboxEvent, Long> {

    @Query("""
            SELECT e FROM OutboxEvent e
            WHERE e.status = :status
              AND e.nextAttemptAt <= :now
            ORDER BY e.nextAttemptAt ASC, e.id ASC
            """)
    List<OutboxEvent> findReadyEvents(
            @Param("status") OutboxStatus status,
            @Param("now") Instant now,
            Pageable pageable
    );

    List<OutboxEvent> findByAggregateIdOrderByIdAsc(Long aggregateId);
}
