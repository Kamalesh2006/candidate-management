package com.example.candidates.repository.imports;

import com.example.candidates.domain.imports.ImportJob;
import com.example.candidates.domain.imports.ImportJobStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.Optional;

public interface ImportJobRepository extends JpaRepository<ImportJob, Long> {

    /**
     * Multi-pod safe claim query using {@code FOR UPDATE SKIP LOCKED}: picks the oldest
     * PENDING job or a PROCESSING job whose lease expired after a pod crash.
     */
    @Query(
            value = "SELECT * FROM import_jobs "
                    + "WHERE (status = 'PENDING' AND next_attempt_at <= :now) "
                    + "   OR (status = 'PROCESSING' AND next_attempt_at <= :now) "
                    + "ORDER BY next_attempt_at ASC, id ASC "
                    + "LIMIT 1 "
                    + "FOR UPDATE SKIP LOCKED",
            nativeQuery = true
    )
    Optional<ImportJob> claimNextAvailableForUpdateSkipLocked(@Param("now") Instant now);

    Optional<ImportJob> findFirstByCreatedByAndFileHashAndStatusInAndCreatedAtAfterOrderByIdDesc(
            String createdBy,
            String fileHash,
            Collection<ImportJobStatus> statuses,
            Instant after
    );
}
