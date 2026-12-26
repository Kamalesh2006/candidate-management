package com.example.candidates.repository.idempotency;

import com.example.candidates.domain.idempotency.IdempotencyKey;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface IdempotencyKeyRepository extends JpaRepository<IdempotencyKey, Long> {

    /**
     * Atomically claims an idempotency key without throwing on duplicate-key conflict
     * (supported on MySQL 8.x and H2 MODE=MySQL). Returns 1 if claimed, 0 if already present.
     */
    @Modifying
    @Query(
            value = "INSERT IGNORE INTO idempotency_keys "
                    + "(actor, endpoint, idempotency_key, request_hash, status, created_at, expires_at) "
                    + "VALUES (:actor, :endpoint, :idempotencyKey, :requestHash, 'IN_PROGRESS', :createdAt, :expiresAt)",
            nativeQuery = true
    )
    int insertIgnore(
            @Param("actor") String actor,
            @Param("endpoint") String endpoint,
            @Param("idempotencyKey") String idempotencyKey,
            @Param("requestHash") String requestHash,
            @Param("createdAt") Instant createdAt,
            @Param("expiresAt") Instant expiresAt
    );

    /**
     * Current read ({@code FOR SHARE} on MySQL 8, {@code FOR UPDATE} on H2) so a racing retry
     * always sees the committed row bypassing MySQL {@code REPEATABLE READ} snapshots.
     */
    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("""
            SELECT k FROM IdempotencyKey k
            WHERE k.actor = :actor
              AND k.endpoint = :endpoint
              AND k.idempotencyKey = :idempotencyKey
            """)
    Optional<IdempotencyKey> findByScopeForShare(
            @Param("actor") String actor,
            @Param("endpoint") String endpoint,
            @Param("idempotencyKey") String idempotencyKey
    );

    @Modifying
    @Query("""
            UPDATE IdempotencyKey k
            SET k.status = com.example.candidates.domain.idempotency.IdempotencyStatus.COMPLETED,
                k.resourceId = :resourceId
            WHERE k.actor = :actor
              AND k.endpoint = :endpoint
              AND k.idempotencyKey = :idempotencyKey
            """)
    int markCompleted(
            @Param("actor") String actor,
            @Param("endpoint") String endpoint,
            @Param("idempotencyKey") String idempotencyKey,
            @Param("resourceId") Long resourceId
    );

    @Modifying
    @Query("DELETE FROM IdempotencyKey k WHERE k.id = :id AND k.expiresAt <= :now")
    int deleteExpiredById(@Param("id") Long id, @Param("now") Instant now);

    @Query("SELECT k.id FROM IdempotencyKey k WHERE k.expiresAt <= :cutoff ORDER BY k.expiresAt ASC, k.id ASC")
    List<Long> findExpiredIds(@Param("cutoff") Instant cutoff, Pageable pageable);

    @Modifying
    @Query("DELETE FROM IdempotencyKey k WHERE k.id IN :ids AND k.expiresAt <= :cutoff")
    int deleteExpiredByIds(@Param("ids") List<Long> ids, @Param("cutoff") Instant cutoff);
}
