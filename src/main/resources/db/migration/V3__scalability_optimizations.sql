-- V3__scalability_optimizations.sql
-- Adds optimistic locking and composite indexes aligned to high-volume reads,
-- multi-criteria filtering, and keyset (cursor) pagination.
-- Compatible with both MySQL 8.x and H2 MODE=MySQL.

ALTER TABLE candidates
    ADD COLUMN version BIGINT NOT NULL DEFAULT 0;

-- Matches keyset pagination & default sort:
-- WHERE is_archived = FALSE AND (updated_at, id) < (?, ?) ORDER BY updated_at DESC, id DESC
CREATE INDEX idx_candidates_archived_updated_id ON candidates (is_archived, updated_at, id);

-- Supports common multi-criteria filter combinations without full table scans
CREATE INDEX idx_candidates_archived_status_loc ON candidates (is_archived, status, location);
CREATE INDEX idx_candidates_archived_exp_sal    ON candidates (is_archived, years_experience, expected_salary);
