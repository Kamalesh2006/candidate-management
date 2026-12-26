-- V8__add_bulk_import_tables.sql
-- Self-contained, multi-pod portable bulk CSV import tables:
--   import_jobs       : job status, progress checkpoints, and SKIP LOCKED lease state
--   import_job_files  : staged UTF-8 CSV content (deleted automatically once job completes)
--   import_job_errors : row-level validation/conflict errors (PII-free)
-- Compatible with both MySQL 8.x and H2 MODE=MySQL.

CREATE TABLE import_jobs (
    id                 BIGINT       NOT NULL AUTO_INCREMENT,
    created_by         VARCHAR(100) NOT NULL,
    file_name          VARCHAR(255) NOT NULL,
    file_hash          VARCHAR(64)  NOT NULL,
    status             VARCHAR(30)  NOT NULL DEFAULT 'PENDING',
    total_rows         INT          NOT NULL DEFAULT 0,
    processed_rows     INT          NOT NULL DEFAULT 0,
    succeeded_rows     INT          NOT NULL DEFAULT 0,
    failed_rows        INT          NOT NULL DEFAULT 0,
    last_processed_row INT          NOT NULL DEFAULT 0,
    attempt_count      INT          NOT NULL DEFAULT 0,
    next_attempt_at    TIMESTAMP(6) NOT NULL,
    started_at         TIMESTAMP(6) NULL,
    completed_at       TIMESTAMP(6) NULL,
    error_message      VARCHAR(500) NULL,
    created_at         TIMESTAMP(6) NOT NULL,
    updated_at         TIMESTAMP(6) NOT NULL,
    CONSTRAINT pk_import_jobs PRIMARY KEY (id),
    CONSTRAINT chk_import_jobs_status CHECK (
        status IN ('PENDING', 'PROCESSING', 'COMPLETED', 'COMPLETED_WITH_ERRORS', 'FAILED')
    )
);

CREATE TABLE import_job_files (
    job_id     BIGINT       NOT NULL,
    content    LONGTEXT     NOT NULL,
    created_at TIMESTAMP(6) NOT NULL,
    CONSTRAINT pk_import_job_files PRIMARY KEY (job_id),
    CONSTRAINT fk_import_job_files_job FOREIGN KEY (job_id)
        REFERENCES import_jobs (id) ON DELETE CASCADE
);

CREATE TABLE import_job_errors (
    id            BIGINT       NOT NULL AUTO_INCREMENT,
    job_id        BIGINT       NOT NULL,
    row_number    INT          NOT NULL,
    error_message VARCHAR(500) NOT NULL,
    created_at    TIMESTAMP(6) NOT NULL,
    CONSTRAINT pk_import_job_errors PRIMARY KEY (id),
    CONSTRAINT fk_import_job_errors_job FOREIGN KEY (job_id)
        REFERENCES import_jobs (id) ON DELETE CASCADE
);

CREATE INDEX idx_import_jobs_status_next     ON import_jobs (status, next_attempt_at, id);
CREATE INDEX idx_import_jobs_creator_hash    ON import_jobs (created_by, file_hash);
CREATE INDEX idx_import_job_errors_job_row   ON import_job_errors (job_id, row_number);
