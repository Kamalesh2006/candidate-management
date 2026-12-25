---
name: candidate-crud-standards
description: >-
  Engineering standards, evaluation rubric, and quality checklist for the
  Java Spring Boot + MySQL Candidate Information CRUD application. Activate this
  skill whenever designing, scaffolding, coding, refactoring, testing, reviewing,
  or documenting any part of this application (database schema, Flyway
  migrations, connectors, repositories, services, controllers, DTOs, error
  handling, automated tests, or StartUp.md).
---

# Candidate CRUD Engineering & Evaluation Standards

Use this skill as the living quality bar whenever working on the Java + Spring
Boot + MySQL Candidate Information CRUD application.

## Locked Technical Decisions
- **Language / Framework:** Java + Spring Boot (prefer Maven Wrapper `mvnw` so no global Maven install is required; verify JDK compatibility with the chosen Spring Boot / Hibernate versions).
- **Database:** **MySQL 8.x** (`utf8mb4` / `utf8mb4_0900_ai_ci`), official `com.mysql:mysql-connector-j` JDBC driver.
- **Connection Pool:** **HikariCP** (Spring Boot default), explicitly documented via `application.yml` and env vars (never hardcode secrets/passwords in source control).
- **Data Access Layer:** **Spring Data JPA (Hibernate)** with **`JpaSpecificationExecutor`** for dynamic, type-safe multi-criteria filtering and search (avoid string-concatenated SQL).
- **Schema Management:** **Flyway** versioned SQL migrations (`V1__init.sql`, `V2__seed_data.sql`) with `spring.jpa.hibernate.ddl-auto=validate` in normal profiles so the SQL schema is the single source of truth.
- **Deliverable Runbook:** Maintain **`StartUp.md`** at the project root so anyone can start MySQL, configure env vars, run the app, run tests, and call the API on a fresh laptop.

## Mandatory Evaluation Criteria Checklist

Every design decision, code change, and review must satisfy these 11 criteria:

1. **Java & Software Engineering Fundamentals**
   - Clean layered architecture: `controller` → `service` → `repository` (strictly no repository calls from controllers, no HTTP types in services).
   - Use constructor injection (never field `@Autowired`).
   - Use immutable Java `record` DTOs for API request/response payloads; never expose JPA `@Entity` classes directly in controllers.
   - Use `BigDecimal` for monetary/decimal fields (`expected_salary`, `years_experience`), enums for bounded domains (`CandidateStatus`), and proper `equals`/`hashCode` on entities (avoid Lombok `@Data` on JPA entities).
   - Enforce single responsibility and clean custom domain exceptions (`ResourceNotFoundException`, `DuplicateResourceException`, etc.).

2. **Problem-Solving Ability**
   - Explicitly handle edge cases: duplicate email (`409`), missing candidate ID (`404`), malformed JSON/invalid enum values (`400`), negative experience/salary (`400`), blank/whitespace-only search terms, SQL `LIKE` wildcard escaping (`%`, `_`, `\`), invalid sort columns, oversized page requests, and empty filter combinations.
   - Design clear update semantics (e.g., reject duplicate email owned by *another* candidate while allowing a candidate to keep their own email).

3. **Code Quality**
   - Keep classes and methods cohesive, readable, and consistently named.
   - No dead code, unused imports, leftover debug logs, or unused dependencies.
   - Mark read paths with `@Transactional(readOnly = true)` and write paths with `@Transactional`.
   - Externalize configuration cleanly via environment variables with safe local defaults where appropriate (`DB_HOST`, `DB_PORT`, `DB_NAME`, `DB_USERNAME`, `DB_PASSWORD`).

4. **Design Decisions & Trade-offs**
   - Document *why* key choices were made (e.g., MySQL + HikariCP + Spring Data JPA `Specifications` + Flyway + DTO mapping + hard vs. soft delete + H2 MySQL-mode vs. real MySQL tests).
   - Prefer simple, maintainable solutions over unnecessary over-engineering (no speculative abstractions or heavy frameworks the problem does not need).

5. **Testing Approach**
   - Cover all layers proportionately:
     - **Unit tests** (JUnit 5 + Mockito): service business logic, duplicate checks, status updates, edge cases.
     - **Data / Specification tests** (`@DataJpaTest`): CRUD persistence, unique/check constraints, keyword search, multi-criteria filtering (single & combined filters), sorting, pagination.
     - **API / Controller tests** (`@WebMvcTest` or `@SpringBootTest` + `MockMvc`): happy paths (`200`/`201`/`204`) and error paths (`400` validation errors, `404` not found, `409` duplicate email, invalid sort/filter params).
   - Be transparent about test database parity: note clearly if automated tests run in H2 `MODE=MySQL` (when MySQL/Docker is absent) vs. a live MySQL instance, and avoid H2-only SQL syntax in Flyway migrations.

6. **API & Data Modelling**
   - RESTful resource routes (`/api/v1/candidates`), proper HTTP verbs and status codes (`GET`, `POST`, `PUT`/`PATCH`, `DELETE`; `200`, `201` with `Location` header, `204`, `400`, `404`, `409`).
   - Consistent structured error responses (RFC 9457 `ProblemDetail` or uniform error JSON with `timestamp`, `status`, `error`, `message`, `fieldErrors`).
   - Strict Bean Validation (`jakarta.validation`) on request DTOs **plus** matching MySQL constraints (`NOT NULL`, `UNIQUE`, `CHECK`, foreign keys with explicit `ON DELETE` rules).
   - Normalized relational schema: `candidates`, `skills`, `candidate_skills` join table (and `candidate_notes` if activity timeline is enabled).
   - Proper MySQL data types (`BIGINT AUTO_INCREMENT`, `VARCHAR(n)`, `DECIMAL(p,s)`, `DATETIME(6)`/`TIMESTAMP`, `utf8mb4`).

7. **Performance & Scalability Thinking**
   - Add targeted B-tree / composite indexes matching real query filters & sorts (`email` unique, `status`, `location`, `years_experience`, `updated_at`, `candidate_skills(skill_id, candidate_id)`).
   - Consider and document MySQL `FULLTEXT` / prefix-index trade-offs vs. leading-wildcard `LIKE '%term%'` scans as data grows.
   - Always paginate search/list endpoints with sensible defaults, a **capped max page size**, and an **explicit whitelist** of sortable columns.
   - Prevent N+1 query bugs on candidate skills/notes (use `JOIN FETCH`, `@EntityGraph`, or batch fetching; watch Hibernate `Pagination` + collection fetch warnings—fetch IDs or use `@BatchSize`!).
   - Configure sensible HikariCP settings and note future scaling paths (read replicas, caching hot reference data like skills, dedicated search engine if needed).

8. **Effective AI Use & Critical Evaluation**
   - Double-check every dependency version, Spring Boot property name, MySQL connector coordinate, and Hibernate annotation against the actual chosen versions (watch out for deprecated `spring.datasource` / Spring Boot 3 vs 4 / JDK compatibility changes).
   - Critically inspect generated queries (especially `distinct` + `Specification` joins + pagination + N+1) and validation edge cases before accepting them.
   - Never assume code works without running compilation and tests when the runtime is available; when MySQL isn't running locally, state explicitly what *was* and *wasn't* verified.

9. **Understanding of the Submitted Implementation**
   - After implementing any major layer or feature, provide a concise walkthrough covering:
     - Request-to-DB flow
     - Key classes and responsibilities
     - Non-obvious design choices, SQL/index rationale, and edge cases
   - Keep code idiomatic and well-explained (comments for *why*, not obvious *what*) so the author can confidently explain and defend every line in an evaluation or interview.

10. **Documentation & Communication**
    - Keep **`StartUp.md`** accurate and ready for another laptop:
      - Prerequisites (Java version, MySQL 8.x, optional Docker snippet if desired)
      - Step-by-step MySQL database & user creation SQL
      - Environment variable setup (macOS/Linux + Windows PowerShell)
      - Run command (`./mvnw spring-boot:run`) and test command (`./mvnw test`)
      - Sample `curl` commands for CRUD, search, multi-filter, and error cases
      - Common troubleshooting steps (port conflicts, MySQL auth plugin, timezone, connection refused)
    - Keep architecture/API docs (`README.md`, design rationale, optional OpenAPI/Swagger UI) concise and consistent with the actual code.

## Verification Workflow Before Finishing Any Coding Step
1. Review changed code against items 1–10 above.
2. Check for N+1 queries, unsafe dynamic sorts, leading-wildcard assumptions, leaked entities, missing validation, and hardcoded credentials.
3. Run the build and test suite (e.g., `./mvnw test`) whenever runnable, and report exact outcomes and any unverified runtime checks (e.g., live MySQL connection if MySQL is not installed on the current machine).
4. Ensure `StartUp.md` and docs stay in sync with every config, env var, migration, or endpoint change.
