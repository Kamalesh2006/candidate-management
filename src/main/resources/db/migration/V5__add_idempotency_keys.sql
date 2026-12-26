-- V5__add_idempotency_keys.sql
-- Stores client-supplied Idempotency-Key records inside the same MySQL transaction as
-- resource creation so retries after network drops replay 201 Created instead of 409 Conflict.
-- Compatible with both MySQL 8.x and H2 MODE=MySQL.
-- Note: Stores only resource_id (not full candidate JSON) to avoid duplicating PII.

CREATE TABLE idempotency_keys (
    id              BIGINT       NOT NULL AUTO_INCREMENT,
    actor           VARCHAR(100) NOT NULL,
    endpoint        VARCHAR(100) NOT NULL,
    idempotency_key VARCHAR(128) NOT NULL,
    request_hash    VARCHAR(64)  NOT NULL,
    status          VARCHAR(20)  NOT NULL,
    resource_id     BIGINT       NULL,
    created_at      TIMESTAMP(6) NOT NULL,
    expires_at      TIMESTAMP(6) NOT NULL,
    CONSTRAINT pk_idempotency_keys PRIMARY KEY (id),
    CONSTRAINT uk_idempotency_scope UNIQUE (actor, endpoint, idempotency_key),
    CONSTRAINT fk_idempotency_candidate FOREIGN KEY (resource_id)
        REFERENCES candidates (id) ON DELETE SET NULL,
    CONSTRAINT chk_idempotency_status CHECK (status IN ('IN_PROGRESS', 'COMPLETED'))
);

-- Supports low-lock batched cleanup of expired keys.
CREATE INDEX idx_idempotency_expires_at ON idempotency_keys (expires_at);
