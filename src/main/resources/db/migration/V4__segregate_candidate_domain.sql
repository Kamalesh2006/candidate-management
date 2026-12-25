-- V4__segregate_candidate_domain.sql
-- Segregates sensitive and multi-valued candidate data into dedicated normalized tables
-- so normal candidate queries never read compensation or street address columns.
-- Compatible with MySQL 8.x and H2 MODE=MySQL.

CREATE TABLE departments (
    id          BIGINT       NOT NULL AUTO_INCREMENT,
    code        VARCHAR(32)  NOT NULL,
    name        VARCHAR(120) NOT NULL,
    description VARCHAR(300),
    CONSTRAINT pk_departments PRIMARY KEY (id),
    CONSTRAINT uk_departments_code UNIQUE (code)
);

INSERT INTO departments (code, name, description) VALUES
    ('ENG',      'Engineering',          'Core application and backend engineering'),
    ('PLATFORM', 'Platform Engineering', 'Cloud infrastructure, DevOps, and reliability'),
    ('DATA',     'Data Engineering',     'Analytics, pipelines, and data platforms'),
    ('PRODUCT',  'Product Engineering',  'Full-stack and customer-facing product teams'),
    ('HR',       'Human Resources',      'Talent acquisition and people operations'),
    ('FINANCE',  'Finance',              'Financial planning and accounting');

-- Dedicated 1:1 table for candidate whereabouts (street/postal fields restricted to HR/ADMIN).
CREATE TABLE candidate_whereabouts (
    candidate_id       BIGINT       NOT NULL,
    address_line       VARCHAR(255),
    city               VARCHAR(100),
    state              VARCHAR(100),
    country            VARCHAR(100),
    postal_code        VARCHAR(20),
    work_mode          VARCHAR(20)  NOT NULL DEFAULT 'HYBRID',
    preferred_location VARCHAR(150),
    updated_at         TIMESTAMP(6) NOT NULL,
    CONSTRAINT pk_candidate_whereabouts PRIMARY KEY (candidate_id),
    CONSTRAINT fk_whereabouts_candidate FOREIGN KEY (candidate_id)
        REFERENCES candidates (id) ON DELETE CASCADE,
    CONSTRAINT chk_whereabouts_work_mode CHECK (work_mode IN ('ONSITE', 'HYBRID', 'REMOTE'))
);

-- Dedicated 1:1 table for compensation (strictly restricted to HR/ADMIN).
CREATE TABLE candidate_compensation (
    candidate_id       BIGINT         NOT NULL,
    current_salary     DECIMAL(12, 2),
    expected_salary    DECIMAL(12, 2),
    currency           VARCHAR(3)     NOT NULL DEFAULT 'INR',
    notice_period_days INT,
    updated_at         TIMESTAMP(6)   NOT NULL,
    CONSTRAINT pk_candidate_compensation PRIMARY KEY (candidate_id),
    CONSTRAINT fk_compensation_candidate FOREIGN KEY (candidate_id)
        REFERENCES candidates (id) ON DELETE CASCADE,
    CONSTRAINT chk_comp_current_salary CHECK (current_salary IS NULL OR current_salary >= 0),
    CONSTRAINT chk_comp_expected_salary CHECK (expected_salary IS NULL OR expected_salary >= 0),
    CONSTRAINT chk_comp_notice_days CHECK (notice_period_days IS NULL OR (notice_period_days >= 0 AND notice_period_days <= 365))
);

-- Dedicated 1:N history table for current and previous departments / transfers.
CREATE TABLE candidate_department_history (
    id            BIGINT       NOT NULL AUTO_INCREMENT,
    candidate_id  BIGINT       NOT NULL,
    department_id BIGINT       NOT NULL,
    role_title    VARCHAR(150),
    start_date    DATE         NOT NULL,
    end_date      DATE         NULL,
    notes         VARCHAR(500),
    created_at    TIMESTAMP(6) NOT NULL,
    CONSTRAINT pk_candidate_dept_history PRIMARY KEY (id),
    CONSTRAINT fk_dept_hist_candidate FOREIGN KEY (candidate_id)
        REFERENCES candidates (id) ON DELETE CASCADE,
    CONSTRAINT fk_dept_hist_department FOREIGN KEY (department_id)
        REFERENCES departments (id),
    CONSTRAINT chk_dept_hist_dates CHECK (end_date IS NULL OR end_date >= start_date)
);

-- Add current department reference to candidates.
ALTER TABLE candidates
    ADD COLUMN current_department_id BIGINT NULL;

ALTER TABLE candidates
    ADD CONSTRAINT fk_candidates_current_department
        FOREIGN KEY (current_department_id) REFERENCES departments (id);

-- Backfill whereabouts from legacy candidates.location.
INSERT INTO candidate_whereabouts (candidate_id, city, country, work_mode, preferred_location, updated_at)
SELECT id,
       location,
       CASE WHEN location = 'Remote' THEN NULL ELSE 'India' END,
       CASE WHEN location = 'Remote' THEN 'REMOTE' ELSE 'HYBRID' END,
       location,
       updated_at
FROM candidates
WHERE location IS NOT NULL;

-- Backfill compensation from legacy candidates.expected_salary.
INSERT INTO candidate_compensation (candidate_id, expected_salary, currency, updated_at)
SELECT id, expected_salary, 'INR', updated_at
FROM candidates
WHERE expected_salary IS NOT NULL;

-- Backfill realistic current departments for seeded candidates.
UPDATE candidates SET current_department_id = (SELECT id FROM departments WHERE code = 'ENG')
WHERE email IN ('ananya.rao@example.com', 'rohan.mehta@example.com', 'vikram.desai@example.com', 'arjun.verma@example.com');

UPDATE candidates SET current_department_id = (SELECT id FROM departments WHERE code = 'PRODUCT')
WHERE email = 'priya.nair@example.com';

UPDATE candidates SET current_department_id = (SELECT id FROM departments WHERE code = 'PLATFORM')
WHERE email IN ('karthik.s@example.com', 'sneha.kulkarni@example.com');

UPDATE candidates SET current_department_id = (SELECT id FROM departments WHERE code = 'DATA')
WHERE email = 'meera.joshi@example.com';

-- Backfill active department history entries (end_date IS NULL).
INSERT INTO candidate_department_history (candidate_id, department_id, role_title, start_date, end_date, notes, created_at)
SELECT id, current_department_id, current_title, DATE '2025-01-01', NULL, 'Current assignment', created_at
FROM candidates
WHERE current_department_id IS NOT NULL;

-- Seed previous department transfers so previousDepartment queries work out of the box.
INSERT INTO candidate_department_history (candidate_id, department_id, role_title, start_date, end_date, notes, created_at)
SELECT c.id, d.id, 'Software Engineer', DATE '2022-06-01', DATE '2024-12-31', 'Transferred to Engineering', c.created_at
FROM candidates c CROSS JOIN departments d
WHERE c.email = 'ananya.rao@example.com' AND d.code = 'PLATFORM';

INSERT INTO candidate_department_history (candidate_id, department_id, role_title, start_date, end_date, notes, created_at)
SELECT c.id, d.id, 'Senior Backend Engineer', DATE '2021-03-01', DATE '2024-12-31', 'Moved to Platform leadership', c.created_at
FROM candidates c CROSS JOIN departments d
WHERE c.email = 'karthik.s@example.com' AND d.code = 'ENG';

-- Remove legacy indexes before dropping segregated columns from candidates.
ALTER TABLE candidates DROP INDEX idx_candidates_location;
ALTER TABLE candidates DROP INDEX idx_candidates_salary;
ALTER TABLE candidates DROP INDEX idx_candidates_archived_status_loc;
ALTER TABLE candidates DROP INDEX idx_candidates_archived_exp_sal;

ALTER TABLE candidates DROP COLUMN location;
ALTER TABLE candidates DROP COLUMN expected_salary;

-- Add new indexes aligned to the segregated schema.
CREATE INDEX idx_candidates_archived_dept     ON candidates (is_archived, current_department_id);
CREATE INDEX idx_candidates_archived_exp      ON candidates (is_archived, years_experience);
CREATE INDEX idx_whereabouts_city_mode        ON candidate_whereabouts (city, work_mode);
CREATE INDEX idx_whereabouts_country          ON candidate_whereabouts (country);
CREATE INDEX idx_compensation_expected        ON candidate_compensation (expected_salary);
CREATE INDEX idx_dept_history_cand_end        ON candidate_department_history (candidate_id, end_date);
CREATE INDEX idx_dept_history_dept_cand       ON candidate_department_history (department_id, candidate_id);
