-- V1__init.sql
-- Core schema for Candidate Management API (compatible with MySQL 8.x and H2 MODE=MySQL).
-- Note: Create the MySQL database with CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci
-- (documented in StartUp.md) so Unicode text and sorting behave consistently.

CREATE TABLE candidates (
    id               BIGINT         NOT NULL AUTO_INCREMENT,
    first_name       VARCHAR(100)   NOT NULL,
    last_name        VARCHAR(100)   NOT NULL,
    email            VARCHAR(255)   NOT NULL,
    phone            VARCHAR(30),
    location         VARCHAR(150),
    current_title    VARCHAR(150),
    current_company  VARCHAR(150),
    years_experience DECIMAL(4, 1)  NOT NULL,
    expected_salary  DECIMAL(12, 2),
    status           VARCHAR(20)    NOT NULL DEFAULT 'NEW',
    resume_url       VARCHAR(500),
    notes            TEXT,
    is_archived      BOOLEAN        NOT NULL DEFAULT FALSE,
    archived_at      TIMESTAMP(6)   NULL,
    created_at       TIMESTAMP(6)   NOT NULL,
    updated_at       TIMESTAMP(6)   NOT NULL,
    CONSTRAINT pk_candidates PRIMARY KEY (id),
    CONSTRAINT uk_candidates_email UNIQUE (email),
    CONSTRAINT chk_candidates_experience CHECK (years_experience >= 0 AND years_experience <= 80),
    CONSTRAINT chk_candidates_salary CHECK (expected_salary IS NULL OR expected_salary >= 0),
    CONSTRAINT chk_candidates_status CHECK (
        status IN ('NEW', 'SCREENING', 'INTERVIEW', 'OFFERED', 'HIRED', 'REJECTED', 'ON_HOLD')
    )
);

CREATE TABLE skills (
    id              BIGINT       NOT NULL AUTO_INCREMENT,
    name            VARCHAR(80)  NOT NULL,
    normalized_name VARCHAR(80)  NOT NULL,
    CONSTRAINT pk_skills PRIMARY KEY (id),
    CONSTRAINT uk_skills_normalized_name UNIQUE (normalized_name)
);

CREATE TABLE candidate_skills (
    candidate_id BIGINT NOT NULL,
    skill_id     BIGINT NOT NULL,
    CONSTRAINT pk_candidate_skills PRIMARY KEY (candidate_id, skill_id),
    CONSTRAINT fk_candidate_skills_candidate FOREIGN KEY (candidate_id)
        REFERENCES candidates (id) ON DELETE CASCADE,
    CONSTRAINT fk_candidate_skills_skill FOREIGN KEY (skill_id)
        REFERENCES skills (id) ON DELETE CASCADE
);

-- Indexes aligned to search, multi-criteria filtering, and default sorting.
CREATE INDEX idx_candidates_archived_updated ON candidates (is_archived, updated_at);
CREATE INDEX idx_candidates_archived_status  ON candidates (is_archived, status);
CREATE INDEX idx_candidates_location         ON candidates (location);
CREATE INDEX idx_candidates_experience       ON candidates (years_experience);
CREATE INDEX idx_candidates_salary           ON candidates (expected_salary);
CREATE INDEX idx_candidates_last_name        ON candidates (last_name);
CREATE INDEX idx_candidate_skills_skill      ON candidate_skills (skill_id, candidate_id);
