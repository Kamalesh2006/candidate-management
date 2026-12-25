package com.example.candidates.repository.candidate;

import com.example.candidates.domain.candidate.Candidate;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface CandidateRepository extends JpaRepository<Candidate, Long>, JpaSpecificationExecutor<Candidate> {

    @EntityGraph(attributePaths = {"skills", "currentDepartment"})
    Optional<Candidate> findWithSkillsById(Long id);

    /**
     * Narrow projection for duplicate-email checks on create: reads only (id, is_archived)
     * using an exact lookup on {@code uk_candidates_email} (no {@code LOWER()/UPPER()} wrapper)
     * instead of hydrating the full entity including TEXT {@code notes}.
     */
    record EmailConflictView(Long id, boolean archived) {
    }

    @Query("""
            SELECT new com.example.candidates.repository.candidate.CandidateRepository$EmailConflictView(c.id, c.archived)
            FROM Candidate c
            WHERE c.email = :email
            """)
    Optional<EmailConflictView> findEmailConflictByEmail(@Param("email") String email);

    // Exact match uses uk_candidates_email directly (emails are normalized to lowercase on write,
    // and MySQL utf8mb4_0900_ai_ci is already case-insensitive).
    boolean existsByEmailAndIdNot(String email, Long id);

    // Keyset (cursor) queries avoid O(N) OFFSET scans on large tables.
    @Query("""
            SELECT c FROM Candidate c
            WHERE c.archived = false
            ORDER BY c.updatedAt DESC, c.id DESC
            """)
    List<Candidate> findActiveFirstPage(Pageable pageable);

    @Query("""
            SELECT c FROM Candidate c
            WHERE c.archived = false
              AND (c.updatedAt < :cursorUpdatedAt
                   OR (c.updatedAt = :cursorUpdatedAt AND c.id < :cursorId))
            ORDER BY c.updatedAt DESC, c.id DESC
            """)
    List<Candidate> findActiveAfterCursor(
            @Param("cursorUpdatedAt") Instant cursorUpdatedAt,
            @Param("cursorId") Long cursorId,
            Pageable pageable
    );

    // Selects expired archived IDs in bounded batches for low-lock retention cleanup.
    @Query("""
            SELECT c.id FROM Candidate c
            WHERE c.archived = true
              AND c.archivedAt IS NOT NULL
              AND c.archivedAt < :cutoff
            ORDER BY c.archivedAt ASC, c.id ASC
            """)
    List<Long> findExpiredArchivedIds(@Param("cutoff") Instant cutoff, Pageable pageable);

    @Modifying
    @Query("DELETE FROM Candidate c WHERE c.id IN :ids AND c.archived = true")
    int deleteArchivedByIds(@Param("ids") List<Long> ids);
}
