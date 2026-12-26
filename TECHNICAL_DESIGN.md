# Technical & Design Document (`TECHNICAL_DESIGN.md`)

A concise architectural overview of the **Candidate Management Application** — a full-stack **Java 21 / Spring Boot 3.5.16 / MySQL 8** web portal and REST API for managing candidate records with strict role-based segregation, search/filtering, async pipelines, and production-grade operational safeguards.

---

## 1. System Overview & Architecture

The application follows a strict layered architecture with zero entity leakage across API boundaries and constructor injection throughout:

```mermaid
flowchart LR
    UI["Web Portal SPA (HTML/CSS/JS)<br/>or REST Client"] --> SEC["Security Filter Chain<br/>(Correlation ID + Request & Photo Guards + JWT RS)"]
    SEC --> CTRL["Controllers<br/>(REST DTOs + Bean Validation)"]
    CTRL --> SVC["Services<br/>(@Transactional, RBAC, Cache, Outbox)"]
    SVC --> REPO["Spring Data JPA<br/>(Specifications, BatchSize, Fluent Cursor API)"]
    REPO --> MYSQL[("MySQL 8.x<br/>(Flyway V1–V10, HikariCP)")]
    SVC -.-> REDIS[("Redis<br/>(Read Cache)")]
    SVC --> OUTBOX["OutboxPublisherJob<br/>(SKIP LOCKED)"]
    OUTBOX -.-> KAFKA["Apache Kafka<br/>(Optional Async Relay)"]
    KAFKA -.-> ES[("Elasticsearch<br/>(Search Index, No PII/Salary)")]
    KAFKA -.-> THUMB["Thumbnail Consumer<br/>(candidate_photo_thumbnails)"]
```

### Core Technology Stack

| Layer | Choice |
|---|---|
| Language / Runtime | Java 21 LTS, Maven Wrapper (`./mvnw`) |
| Framework | Spring Boot 3.5.16 (Web, Validation, Data JPA, Security, OAuth2 Resource Server, AOP, Actuator) |
| Database & Migrations | MySQL 8.x (`utf8mb4_0900_ai_ci`), HikariCP, Flyway 11 (`V1`–`V10`), `ddl-auto: validate` |
| Distributed Cache | Redis (`RedisCacheManager`, typed JSON serialization, non-blocking `SCAN` eviction) |
| Async / Search (Optional) | Apache Kafka (`spring-kafka`) via Transactional Outbox + Elasticsearch (`CandidateSearchDocument`) |
| Multi-Pod Locking | ShedLock over JDBC (`shedlock` table) + `FOR UPDATE SKIP LOCKED` leases |
| API Docs | SpringDoc OpenAPI / Swagger UI 2.9.1 (disabled in `prod`) |
| Frontend UI | Zero-build static SPA (`src/main/resources/static/`) served with History API routes (`SpaRouteController`) |
| Logging | Spring AOP (`LoggingAspect`) + MDC `X-Request-Id` (`RequestCorrelationFilter`) + Logback (JSON stdout in `prod`) |

---

## 2. Database Schema & Domain Segregation (`V1`–`V10`)

The schema is **vertically segregated** so high-frequency list/search queries touch only `candidates`, `departments`, and batched `skills` — never residential addresses, compensation, or binary photo blobs.

| Migration | Purpose |
|---|---|
| `V1__init.sql` | Core `candidates`, `skills`, `candidate_skills` tables, `CHECK` constraints, and baseline indexes |
| `V2__seed_data.sql` | Seeds 12 skills and 8 realistic candidates (7 active, 1 archived) |
| `V3__scalability_optimizations.sql` | Optimistic locking `version` column + composite indexes aligned to sort/filter paths |
| `V4__segregate_candidate_domain.sql` | Adds `departments`, `candidate_whereabouts` (1:1), `candidate_compensation` (1:1), `candidate_department_history` (1:N); backfills and drops legacy `location`/`expected_salary` from `candidates` |
| `V5__add_idempotency_keys.sql` | Adds `idempotency_keys` (stores only `resource_id` + payload hash, zero duplicated PII) |
| `V6__add_outbox_events.sql` | Transactional `outbox_events` table with lease/retry columns |
| `V7__add_shedlock.sql` | JDBC lock table for multi-pod `@Scheduled` job coordination |
| `V8__add_bulk_import_tables.sql` | `import_jobs`, `import_job_files` (deleted on completion), `import_job_errors` (PII-free) |
| `V9__add_candidate_photos.sql` | Adds `candidates.has_photo` flag + segregated `candidate_photos` (`MEDIUMBLOB`, MIME & size `CHECK`s) |
| `V10__add_candidate_photo_thumbnails.sql` | Adds `candidate_photos.version` + segregated `candidate_photo_thumbnails` (stale-event-safe via `source_version`) |

---

## 3. REST API Surface & Request Flow

All `/api/v1/**` endpoints (except `POST /api/v1/auth/token`) require a signed **HS256 JWT Bearer token**. Validation and security errors return a consistent JSON structure (`ApiErrorResponse`) via `GlobalExceptionHandler` (`400`, `401`, `403`, `404`, `409`, `413`, `414`, `415`, `422`, `500`).

| Group | Endpoints | Access |
|---|---|---|
| Auth | `POST /api/v1/auth/token` | Public |
| Candidates | `POST /candidates` (`Idempotency-Key`), `GET /candidates/{id}`, `GET /candidates`, `POST /candidates/search`, `PUT /candidates/{id}`, `PATCH /candidates/{id}/status`, `GET /candidates/cursor` *(deprecated)* | Read: All auth; Write: `RECRUITER`, `HR`, `ADMIN` |
| Lifecycle & Export | `DELETE /candidates/{id}` (soft archive), `POST /candidates/{id}/restore`, `GET /candidates/export` (CSV) | `HR`, `ADMIN` |
| Whereabouts | `GET` / `PUT /candidates/{id}/whereabouts` | `RECRUITER` (street/postal redacted & preserved), `HR`, `ADMIN` |
| Compensation | `GET` / `PUT /candidates/{id}/compensation` | `HR`, `ADMIN` only |
| Departments & History | `GET /departments`, `POST /departments`, `GET /candidates/{id}/department-history`, `POST /candidates/{id}/department-transfers` | Read: All auth; Transfer: `RECRUITER`+; Create dept: `HR`, `ADMIN` |
| Photos | `GET /candidates/{id}/photo`, `GET /candidates/{id}/photo/thumbnail`, `PUT /candidates/{id}/photo`, `DELETE /candidates/{id}/photo` | Read: All auth; Write/Delete: `RECRUITER`, `HR`, `ADMIN` |
| Bulk CSV Import | `POST /candidates/imports` (`202 Accepted`), `GET /candidates/imports/{jobId}`, `GET /candidates/imports/{jobId}/errors` | `HR`, `ADMIN` |
| Reference | `GET /api/v1/skills` (cached) | All auth |
| SPA Routes | `/`, `/candidates/list`, `/candidates/{id}/details` | Public (shell only; API calls require JWT) |

### Typical Write Flow (`POST /api/v1/candidates`)
1. `RequestCorrelationFilter` assigns/sanitizes `X-Request-Id` in MDC; `RequestSecurityFilter` enforces basic request hygiene.
2. Spring Security validates the JWT signature and populates authorities.
3. `CandidateController` validates `CandidateRequest` (`jakarta.validation` + strict Jackson `fail-on-unknown-properties: true`).
4. If `Idempotency-Key` is present, `IdempotencyService` guards the write atomically inside the same DB transaction (`INSERT IGNORE` + `FOR SHARE`), replaying `201` with `Idempotency-Replayed: true` on identical retries or returning `422` on payload mismatch.
5. `CandidateService` checks email conflicts (including archived rows), resolves skills deadlock-safely (sorted `normalized_name` + `insertIgnore` + `FOR SHARE`), saves `Candidate` + initial `CandidateDepartmentHistory`, and inserts a PII-free `OutboxEvent` in the same ACID transaction.
6. After commit, `OutboxPublisherJob` (optional `KAFKA_ENABLED=true`) relays the event to Kafka using `FOR UPDATE SKIP LOCKED`, triggering downstream Elasticsearch indexing.

---

## 4. Security Hardening

- **Stateless JWT Auth (`SecurityConfig`, `JwtConfig`):** BCrypt runs **only once** during login (`POST /api/v1/auth/token`); every subsequent API request validates the HS256 JWT without HTTP sessions or per-request BCrypt overhead.
- **Role-Based Access & Inference Prevention:** Non-HR/ADMIN users receive `403` on `/compensation` and **also** if they attempt to filter by `expectedSalary`, `currentSalary`, `addressLine`, or `postalCode` — preventing binary-search inference of restricted values.
- **Deep Photo Upload Security (`PhotoSecurityValidator`, `PhotoUploadSecurityFilter`):** Guards against oversized uploads (`413`), path traversal and double extensions, MIME/extension/magic-byte spoofing, truncated images (full `ImageIO` decode), decompression bombs (pre-decode dimension/pixel caps), appended polyglot payloads (`PNG IEND`, `JPEG EOI`, `WebP RIFF` length), and embedded script markers.
- **CSV Safety:** Export (`CandidateService.exportCsv`) neutralizes spreadsheet formula injection (`=`, `+`, `-`, `@`, `\t`, `\r`); import tracks SHA-256 `file_hash` and rejects duplicate CSV submissions with `409 Conflict`.
- **Production Fail-Fast (`ProductionSecurityValidator`):** Aborts `prod` startup if DB credentials, role passwords (`< 12` chars), or `JWT_SECRET` (`< 32` chars) are missing or left at demo defaults.
- **PII-Safe Logging:** `LoggingAspect` excludes candidate PII, salaries, addresses, notes, and raw search/filter strings from logs.

---

## 5. Key Design Decisions & Trade-offs

| Decision | Chosen Approach | Trade-off & Rationale |
|---|---|---|
| **Domain Segregation** | 1:1 tables for `whereabouts`, `compensation`, `candidate_photos`, `candidate_photo_thumbnails` | Extra JOIN only on detail views; keeps core list scans narrow, prevents accidental DTO/ES leakage, and isolates RBAC cleanly. |
| **Schema Governance** | Flyway `V1`–`V10` + `ddl-auto: validate` | Single SQL source of truth compatible with both MySQL 8 and H2 `MODE=MySQL`; zero drift between entities and DB. |
| **Soft Delete + Retention** | `is_archived` + `archived_at` + weekly ShedLock purge (`ArchivedCandidateCleanupJob`) | Supports HR restore of mistaken deletes while keeping active indexes small and honoring retention limits. |
| **Pagination** | Both offset (capped at `MAX_OFFSET=10,000`) and keyset `cursor` paging | Familiar page numbers for shallow browsing; `O(log N)` cursor traversal with no `COUNT(*)` for deep scrolling. |
| **Dynamic Filtering** | JPA `Specifications` + whitelisted `CandidateFilterField` + `LIKE` escaping | Type-safe, SQL-injection-free multi-criteria filtering. Leading-wildcard `%term%` scans are documented with an upgrade path in [docs/mysql-fulltext-upgrade.sql](./docs/mysql-fulltext-upgrade.sql) and Elasticsearch sync. |
| **Caching** | Redis with `transactionAware()` & graceful MySQL fallback | Globally consistent evictions across pods; sensitive tables (`whereabouts`, `compensation`) and dynamic search are intentionally uncached. |
| **Async Side Effects** | Transactional Outbox + optional Kafka/ES | Eliminates dual-write loss and keeps HTTP writes fast; degrades gracefully to local MySQL when Kafka/ES are disabled. |
| **Bulk CSV Staging** | DB-backed `import_job_files` (`LONGTEXT`) + chunked JDBC `batchUpdate()` | Portable across pods with zero S3/disk dependency; deleted automatically on completion. Less ideal for multi-GB files, so uploads are capped at `10 MB` / `50,000` rows. |
| **Frontend Stack** | Vanilla HTML/CSS/JS SPA | Zero Node build step required to run the Spring Boot app; fast startup and easy inspection. |
| **Photo Storage** | Segregated MySQL `MEDIUMBLOB` + async thumbnail | Self-contained with ACID consistency and cascading deletes; for high-scale CDN traffic, migrate blobs to object storage (e.g., S3). |

---

## 6. Performance & Scalability Summary

See [SCALABILITY.md](./SCALABILITY.md) for the full growth roadmap. Highlights already built in:
- **N+1 prevention:** `@BatchSize(size = 50)` for list views, `@EntityGraph` for single reads, correlated `EXISTS` subqueries for skill/department history filters.
- **Composite indexes:** `(is_archived, updated_at, id)` for cursor pagination and status/experience filter combinations.
- **Concurrency:** Optimistic locking (`@Version` + `expectedVersion` → `409 Conflict`), idempotent `skill` inserts ordered alphabetically to avoid InnoDB deadlocks, `FOR UPDATE SKIP LOCKED` workers for outbox and CSV imports.
- **Guardrails:** `MAX_PAGE_SIZE = 100`, `MAX_QUERY_LENGTH = 100`, `MAX_SKILL_FILTERS = 10`, `MAX_DYNAMIC_FILTERS = 15`, `MAX_SORT_CLAUSES = 3`, `open-in-view: false`, JDBC batching (`batch_size: 50`, `rewriteBatchedStatements=true`), graceful shutdown (`20s`).

---

## 7. Automated Testing & Database Parity

- **Backend suite (`./mvnw -B test`):** **105 tests across 19 test classes (0 failures, 0 errors, 0 skipped)** covering:
  - Unit tests: `CandidateServiceTest` (13), `CandidateValidationTest` (29), `CandidateSearchIndexServiceTest` (3), `GlobalExceptionHandlerTest` (2), `EnvironmentProfileTest` (2).
  - Repository / JPA Specification tests: `CandidateRepositoryIntegrationTest` (8).
  - Security / Filter / Logging / Cache tests: `RequestSecurityFilterTest` (7), `JwtAuthIntegrationTest` (2), `LoggingAspectIntegrationTest` (5), `RedisCacheIntegrationTest` (4).
  - API & Photo Integration tests: `CandidateApiIntegrationTest` (9), `CandidatePhotoIntegrationTest` (4).
  - Concurrency / Idempotency / Async / Multi-Pod tests: `CandidateConcurrentCreateIntegrationTest` (2), `IdempotencyIntegrationTest` (6), `CandidateBulkImportIntegrationTest` (3), `CandidateKafkaPipelineIntegrationTest` (2), `CandidatePhotoThumbnailPipelineIntegrationTest` (1), `ArchivedCandidateCleanupJobIntegrationTest` (1), `MultiPodLockingIntegrationTest` (2).
- **Live API & UI E2E scripts:** `scripts/test-api.sh` (curl + jq smoke tests) and `scripts/test-ui.mjs` (Playwright headless Chromium), both wired into `.github/workflows/ci.yml`.
- **Database parity note:** Maven automated tests run against **H2 in `MODE=MySQL`** executing the exact same Flyway `V1`–`V10` SQL migrations (and embedded Kafka via `spring-kafka-test` where applicable). Because MySQL-specific runtime behaviors (`InnoDB` gap locks, `FOR UPDATE SKIP LOCKED`, `utf8mb4_0900_ai_ci` collation, `rewriteBatchedStatements`) differ from H2, full parity should also be validated against a live MySQL 8 instance using `StartUp.md`.

---

## 8. Scope Note, Known Limitations & Future Improvements

- **Login page & authentication UI (out of scope):** Minimal effort was intentionally spent on the login page UI and full user/identity management flow because they are outside the core scope of this assignment (candidate management CRUD, search/filtering, RBAC segregation, and scalability). The backend uses an `InMemoryUserDetailsManager` seeded from environment variables to support role-based testing (`ADMIN`, `HR`, `RECRUITER`, `INTERVIEWER`); in production, this should be replaced with an external IdP/OIDC provider or DB-backed users with password reset, MFA, and token revocation.
- **Full-text search:** `q` currently uses `LIKE '%term%'` (wildcard-escaped) when Elasticsearch is disabled; enable `ELASTICSEARCH_ENABLED=true` or apply `docs/mysql-fulltext-upgrade.sql` beyond ~100k rows.
- **Object storage:** Moving `candidate_photos` and `import_job_files` to S3/GCS with pre-signed URLs would offload DB storage and memory at scale.
- **Observability:** Add Micrometer/Prometheus metrics and distributed tracing (OpenTelemetry) for p95/p99 latency and HikariCP saturation alerting.
