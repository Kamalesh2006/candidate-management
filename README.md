# Candidate Management Application

A **Java 21 / Spring Boot 3.5.16 / MySQL 8** web portal and REST API for managing **segregated candidate records** (profile, whereabouts, compensation, department history, skills, and profile photos) with **stateless JWT Bearer RBAC**, dynamic `filterBy` search, keyset cursor pagination, Redis caching, transactional outbox + optional Kafka/Elasticsearch pipelines, async CSV bulk import, CSV export, Flyway migrations (`V1`–`V10`), OpenAPI docs, and automated backend/API/UI tests.

## Submission Deliverables

| # | Deliverable | Location |
|---|---|---|
| 1 | **Source code** | `src/main/`, `pom.xml`, `mvnw`, `mvnw.cmd`, `.env.*.example`, `docs/` |
| 2 | **Instructions to run the application** | [StartUp.md](./StartUp.md) |
| 3 | **Automated tests** | `src/test/java/` (105 JUnit tests), `scripts/test-api.sh`, `scripts/test-ui.mjs`, `.github/workflows/ci.yml` |
| 4 | **Short technical / design document** | [TECHNICAL_DESIGN.md](./TECHNICAL_DESIGN.md) *(plus [SCALABILITY.md](./SCALABILITY.md))* |
| 5 | **Short AI usage document** | [AI_USAGE.md](./AI_USAGE.md) |

---

## Quick Start

```bash
# Run automated backend tests (no MySQL required — uses H2 MODE=MySQL + Flyway V1–V10)
./mvnw -B test

# Start the web portal + API standalone (H2 mode, no MySQL needed)
APP_ENV=TEST IMPORT_ENABLED=true ./mvnw spring-boot:run

# Or start with local MySQL 8 (see StartUp.md for DB & env setup)
./mvnw spring-boot:run
```

- **Web Portal UI:** `http://localhost:8080/` *(login page is kept intentionally minimal as it is out of scope for this assignment)*
- **Swagger UI:** `http://localhost:8080/swagger-ui.html` *(disabled in `prod`)*
- **Health Check:** `http://localhost:8080/actuator/health`

---

## Key Capabilities

- **Segregated Schema (`V1`–`V10`):** Core `candidates` never stores residential street addresses, salaries, or binary photos; those live in 1:1 tables (`candidate_whereabouts`, `candidate_compensation`, `candidate_photos`, `candidate_photo_thumbnails`).
- **Stateless JWT RBAC (`POST /api/v1/auth/token`):** Roles `INTERVIEWER`, `RECRUITER`, `HR`, `ADMIN` with field-level redaction and `403` protection against salary/address filter inference.
- **Search, Filter & Pagination:** Dynamic `filterBy` (`=`, `!=`, `contains`, `in`, `>`, `>=`, `<`, `<=`), wildcard-escaped keyword search, whitelisted multi-field sort, capped offset paging, and `O(log N)` keyset cursor paging.
- **Reliability & Concurrency:** Optimistic locking (`@Version` + `expectedVersion`), `Idempotency-Key` replay on create, deadlock-safe skill resolution, transactional outbox (`FOR UPDATE SKIP LOCKED`), ShedLock cleanup jobs, and Redis read caching with graceful MySQL fallback.
- **Bulk Operations & Media:** Async CSV bulk import (`202 Accepted`, DB-staged with row-level error tracking, duplicate hash rejection), formula-safe CSV export, and hardened JPEG/PNG/WebP photo upload (`PhotoSecurityValidator`) with optional async Kafka thumbnailing.
- **Environment Profiles (`APP_ENV`):** `DEV` (MySQL + Swagger + `DEBUG`), `TEST` (H2 `MODE=MySQL` + Swagger), `PROD` (MySQL TLS + Swagger off + JSON stdout logs + fail-fast `ProductionSecurityValidator`).

---

## Verification

- **Backend tests:** `./mvnw -B test` → **105 run, 0 failed, 0 errors, 0 skipped** (19 test classes)
- **Live API smoke tests:** `BASE_URL=http://localhost:8080 bash scripts/test-api.sh`
- **Playwright UI tests:** `BASE_URL=http://localhost:8080 node scripts/test-ui.mjs`
- **CI pipeline:** [`.github/workflows/ci.yml`](./.github/workflows/ci.yml)
