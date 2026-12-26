-- V7__add_shedlock.sql
-- Distributed lock table for ShedLock so @Scheduled cleanup jobs execute on only one pod
-- at a time in multi-instance deployments. Compatible with MySQL 8.x and H2 MODE=MySQL.

CREATE TABLE shedlock (
    name       VARCHAR(64)  NOT NULL,
    lock_until TIMESTAMP(3) NOT NULL,
    locked_at  TIMESTAMP(3) NOT NULL,
    locked_by  VARCHAR(255) NOT NULL,
    CONSTRAINT pk_shedlock PRIMARY KEY (name)
);
