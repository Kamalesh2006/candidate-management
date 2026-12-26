package com.example.candidates.dto.imports;

import com.example.candidates.domain.imports.ImportJob;
import com.example.candidates.domain.imports.ImportJobStatus;

import java.time.Instant;

public record ImportJobResponse(
        Long id,
        String fileName,
        ImportJobStatus status,
        int totalRows,
        int processedRows,
        int succeededRows,
        int failedRows,
        String errorMessage,
        Instant startedAt,
        Instant completedAt,
        Instant createdAt,
        Instant updatedAt
) {
    public static ImportJobResponse from(ImportJob job) {
        return new ImportJobResponse(
                job.getId(),
                job.getFileName(),
                job.getStatus(),
                job.getTotalRows(),
                job.getProcessedRows(),
                job.getSucceededRows(),
                job.getFailedRows(),
                job.getErrorMessage(),
                job.getStartedAt(),
                job.getCompletedAt(),
                job.getCreatedAt(),
                job.getUpdatedAt()
        );
    }
}
