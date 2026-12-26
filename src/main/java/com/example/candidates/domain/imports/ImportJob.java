package com.example.candidates.domain.imports;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/**
 * Tracks bulk CSV import lifecycle, row progress checkpoints, and lease state
 * so any worker pod can claim and resume jobs safely without external file storage.
 */
@Entity
@Table(name = "import_jobs")
public class ImportJob {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "created_by", nullable = false, length = 100)
    private String createdBy;

    @Column(name = "file_name", nullable = false, length = 255)
    private String fileName;

    @Column(name = "file_hash", nullable = false, length = 64)
    private String fileHash;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 30)
    private ImportJobStatus status = ImportJobStatus.PENDING;

    @Column(name = "total_rows", nullable = false)
    private int totalRows;

    @Column(name = "processed_rows", nullable = false)
    private int processedRows;

    @Column(name = "succeeded_rows", nullable = false)
    private int succeededRows;

    @Column(name = "failed_rows", nullable = false)
    private int failedRows;

    @Column(name = "last_processed_row", nullable = false)
    private int lastProcessedRow;

    @Column(name = "attempt_count", nullable = false)
    private int attemptCount;

    @Column(name = "next_attempt_at", nullable = false)
    private Instant nextAttemptAt;

    @Column(name = "started_at")
    private Instant startedAt;

    @Column(name = "completed_at")
    private Instant completedAt;

    @Column(name = "error_message", length = 500)
    private String errorMessage;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected ImportJob() {
    }

    public ImportJob(String createdBy, String fileName, String fileHash, int totalRows, Instant now) {
        this.createdBy = createdBy;
        this.fileName = fileName;
        this.fileHash = fileHash;
        this.status = ImportJobStatus.PENDING;
        this.totalRows = totalRows;
        this.nextAttemptAt = now;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public void claim(Instant now, Instant leaseExpiry) {
        this.status = ImportJobStatus.PROCESSING;
        this.attemptCount += 1;
        this.nextAttemptAt = leaseExpiry;
        if (this.startedAt == null) {
            this.startedAt = now;
        }
        this.updatedAt = now;
    }

    public void recordChunkProgress(int lastRow, int chunkSucceeded, int chunkFailed, Instant now, Instant leaseExpiry) {
        this.lastProcessedRow = lastRow;
        this.processedRows += (chunkSucceeded + chunkFailed);
        this.succeededRows += chunkSucceeded;
        this.failedRows += chunkFailed;
        this.nextAttemptAt = leaseExpiry;
        this.updatedAt = now;
    }

    public void complete(Instant now) {
        this.status = this.failedRows > 0
                ? ImportJobStatus.COMPLETED_WITH_ERRORS
                : ImportJobStatus.COMPLETED;
        this.completedAt = now;
        this.errorMessage = null;
        this.updatedAt = now;
    }

    public void fail(String message, Instant now) {
        this.status = ImportJobStatus.FAILED;
        this.completedAt = now;
        this.errorMessage = message != null && message.length() > 500 ? message.substring(0, 500) : message;
        this.updatedAt = now;
    }

    public Long getId() {
        return id;
    }

    public String getCreatedBy() {
        return createdBy;
    }

    public String getFileName() {
        return fileName;
    }

    public String getFileHash() {
        return fileHash;
    }

    public ImportJobStatus getStatus() {
        return status;
    }

    public int getTotalRows() {
        return totalRows;
    }

    public int getProcessedRows() {
        return processedRows;
    }

    public int getSucceededRows() {
        return succeededRows;
    }

    public int getFailedRows() {
        return failedRows;
    }

    public int getLastProcessedRow() {
        return lastProcessedRow;
    }

    public int getAttemptCount() {
        return attemptCount;
    }

    public Instant getNextAttemptAt() {
        return nextAttemptAt;
    }

    public Instant getStartedAt() {
        return startedAt;
    }

    public Instant getCompletedAt() {
        return completedAt;
    }

    public String getErrorMessage() {
        return errorMessage;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
