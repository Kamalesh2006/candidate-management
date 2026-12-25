-- V2__seed_data.sql
-- Initial realistic sample data so search and multi-criteria filters can be explored immediately.

INSERT INTO skills (name, normalized_name) VALUES
    ('Java', 'java'),
    ('Spring Boot', 'spring boot'),
    ('MySQL', 'mysql'),
    ('PostgreSQL', 'postgresql'),
    ('Docker', 'docker'),
    ('Kubernetes', 'kubernetes'),
    ('React', 'react'),
    ('TypeScript', 'typescript'),
    ('AWS', 'aws'),
    ('Kafka', 'kafka'),
    ('Python', 'python'),
    ('REST API', 'rest api');

INSERT INTO candidates (
    first_name, last_name, email, phone, location, current_title, current_company,
    years_experience, expected_salary, status, resume_url, notes,
    is_archived, archived_at, created_at, updated_at
) VALUES
    ('Ananya', 'Rao', 'ananya.rao@example.com', '+91-9845012345', 'Bengaluru', 'Senior Java Engineer', 'FinCore Labs',
     6.5, 2800000.00, 'INTERVIEW', 'https://example.com/resumes/ananya-rao.pdf', 'Strong microservices and SQL tuning background.',
     FALSE, NULL, TIMESTAMP '2026-12-01 09:00:00', TIMESTAMP '2026-12-18 14:30:00'),
    ('Rohan', 'Mehta', 'rohan.mehta@example.com', '+91-9820111222', 'Mumbai', 'Backend Developer', 'PayStream',
     3.5, 1650000.00, 'SCREENING', 'https://example.com/resumes/rohan-mehta.pdf', 'Good REST API design and MySQL experience.',
     FALSE, NULL, TIMESTAMP '2026-12-03 10:15:00', TIMESTAMP '2026-12-17 11:00:00'),
    ('Priya', 'Nair', 'priya.nair@example.com', '+91-9900222333', 'Bengaluru', 'Full Stack Engineer', 'CloudNine Tech',
     5.0, 2200000.00, 'OFFERED', 'https://example.com/resumes/priya-nair.pdf', 'Balanced Java + React profile; excellent system design round.',
     FALSE, NULL, TIMESTAMP '2026-12-04 08:45:00', TIMESTAMP '2026-12-20 16:00:00'),
    ('Karthik', 'Subramanian', 'karthik.s@example.com', '+91-9840333444', 'Chennai', 'Staff Software Engineer', 'ScaleGrid',
     10.0, 4200000.00, 'NEW', 'https://example.com/resumes/karthik-subramanian.pdf', 'Led distributed event-driven platforms using Kafka and Kubernetes.',
     FALSE, NULL, TIMESTAMP '2026-12-10 12:00:00', TIMESTAMP '2026-12-19 09:20:00'),
    ('Meera', 'Joshi', 'meera.joshi@example.com', '+91-9765444555', 'Pune', 'Data Engineer', 'InsightWorks',
     4.0, 1800000.00, 'INTERVIEW', 'https://example.com/resumes/meera-joshi.pdf', 'Strong Python, PostgreSQL, and AWS data pipelines.',
     FALSE, NULL, TIMESTAMP '2026-12-06 11:30:00', TIMESTAMP '2026-12-16 17:45:00'),
    ('Vikram', 'Desai', 'vikram.desai@example.com', '+91-9898555666', 'Hyderabad', 'Junior Software Engineer', 'AppCraft',
     1.5, 900000.00, 'NEW', 'https://example.com/resumes/vikram-desai.pdf', 'Fresh fundamentals in Java, Spring Boot, and REST APIs.',
     FALSE, NULL, TIMESTAMP '2026-12-12 13:10:00', TIMESTAMP '2026-12-15 10:00:00'),
    ('Sneha', 'Kulkarni', 'sneha.kulkarni@example.com', '+91-9811666777', 'Bengaluru', 'Platform Engineer', 'Orbit Systems',
     7.0, 3100000.00, 'HIRED', 'https://example.com/resumes/sneha-kulkarni.pdf', 'Joined platform team; strong Docker, Kubernetes, and AWS.',
     FALSE, NULL, TIMESTAMP '2026-11-20 09:30:00', TIMESTAMP '2026-12-14 15:15:00'),
    ('Arjun', 'Verma', 'arjun.verma@example.com', '+91-9876777888', 'Remote', 'Software Engineer', 'NovaSoft',
     4.5, 1950000.00, 'REJECTED', 'https://example.com/resumes/arjun-verma.pdf', 'Did not clear database modelling section.',
     TRUE, TIMESTAMP '2026-12-21 10:00:00', TIMESTAMP '2026-11-25 14:00:00', TIMESTAMP '2026-12-21 10:00:00');

-- Map candidate skills via natural keys to avoid hard-coded IDs
INSERT INTO candidate_skills (candidate_id, skill_id)
SELECT c.id, s.id FROM candidates c CROSS JOIN skills s
WHERE (c.email = 'ananya.rao@example.com'      AND s.normalized_name IN ('java', 'spring boot', 'mysql', 'docker', 'rest api'))
   OR (c.email = 'rohan.mehta@example.com'     AND s.normalized_name IN ('java', 'spring boot', 'mysql', 'rest api'))
   OR (c.email = 'priya.nair@example.com'      AND s.normalized_name IN ('java', 'spring boot', 'react', 'typescript', 'postgresql'))
   OR (c.email = 'karthik.s@example.com'       AND s.normalized_name IN ('java', 'spring boot', 'kafka', 'kubernetes', 'aws', 'mysql'))
   OR (c.email = 'meera.joshi@example.com'     AND s.normalized_name IN ('python', 'postgresql', 'aws', 'docker'))
   OR (c.email = 'vikram.desai@example.com'    AND s.normalized_name IN ('java', 'spring boot', 'rest api'))
   OR (c.email = 'sneha.kulkarni@example.com'  AND s.normalized_name IN ('docker', 'kubernetes', 'aws', 'java'))
   OR (c.email = 'arjun.verma@example.com'     AND s.normalized_name IN ('java', 'react', 'mysql'));
