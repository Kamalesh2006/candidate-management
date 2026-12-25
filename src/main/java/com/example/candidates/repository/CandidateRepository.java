package com.example.candidates.repository;

import com.example.candidates.domain.Candidate;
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

    Optional<Candidate> findByEmailIgnoreCase(String email);

    boolean existsByEmailIgnoreCaseAndIdNot(String email, Long id);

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
