package com.example.candidates.repository.outbox;

import com.example.candidates.domain.outbox.OutboxEvent;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;

public interface OutboxEventRepository extends JpaRepository<OutboxEvent, Long> {

    /**
     * Multi-pod safe claim query using {@code FOR UPDATE SKIP LOCKED} (supported on MySQL 8.x
     * and H2 2.x MODE=MySQL). Concurrent pods immediately skip rows currently locked by another
     * pod instead of blocking or double-publishing.
     */
    @Query(
            value = "SELECT * FROM outbox_events "
                    + "WHERE status = 'PENDING' AND next_attempt_at <= :now "
                    + "ORDER BY next_attempt_at ASC, id ASC "
                    + "LIMIT :limit "
                    + "FOR UPDATE SKIP LOCKED",
            nativeQuery = true
    )
    List<OutboxEvent> findReadyEventsForUpdateSkipLocked(
            @Param("now") Instant now,
            @Param("limit") int limit
    );

    List<OutboxEvent> findByAggregateIdOrderByIdAsc(Long aggregateId);
}
