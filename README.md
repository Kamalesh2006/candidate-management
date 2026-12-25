# Candidate Management API

A Java **Spring Boot 3.5** + **MySQL 8** REST API for managing **segregated candidate records** (core profile, whereabouts, compensation, current & previous departments, and skills) with **Spring Security RBAC**, dynamic `filterBy` search, keyset pagination, optimistic locking, non-invasive **Spring AOP** logging, Flyway migrations, OpenAPI docs, and automated tests.

> **New machine setup?** See [StartUp.md](./StartUp.md) for MySQL setup, demo role credentials, environment variables, startup, and `curl` examples.
> **Growth & scaling?** See [SCALABILITY.md](./SCALABILITY.md) for how this scales from thousands to millions of records.

---

## Segregated Database Schema (`V1` → `V4`)

Normal candidate list queries read **only** `candidates` + `departments` + batched `skills` — never touching residential street addresses (`candidate_whereabouts`) or salary data (`candidate_compensation`).

```mermaid
erDiagram
    DEPARTMENTS {
        bigint id PK
        varchar code UK
        varchar name
    }
    CANDIDATES {
        bigint id PK
        varchar first_name
        varchar last_name
        varchar email UK
        varchar phone
        varchar current_title
        varchar current_company
        decimal years_experience
        varchar status
        bigint current_department_id FK
        varchar resume_url
        text notes
        boolean is_archived
        timestamp archived_at
        bigint version
        timestamp created_at
        timestamp updated_at
    }
    CANDIDATE_WHEREABOUTS {
        bigint candidate_id PK,FK
        varchar address_line
        varchar city
        varchar state
        varchar country
        varchar postal_code
        varchar work_mode
        varchar preferred_location
        timestamp updated_at
    }
    CANDIDATE_COMPENSATION {
        bigint candidate_id PK,FK
        decimal current_salary
        decimal expected_salary
        varchar currency
        int notice_period_days
        timestamp updated_at
    }
    CANDIDATE_DEPARTMENT_HISTORY {
        bigint id PK
        bigint candidate_id FK
        bigint department_id FK
        varchar role_title
        date start_date
        date end_date "NULL = current"
        varchar notes
        timestamp created_at
    }
    SKILLS {
        bigint id PK
        varchar name
        varchar normalized_name UK
    }
    CANDIDATE_SKILLS {
        bigint candidate_id PK,FK
        bigint skill_id PK,FK
    }

    DEPARTMENTS ||--o{ CANDIDATES : current_of
    CANDIDATES ||--o| CANDIDATE_WHEREABOUTS : lives_at
    CANDIDATES ||--o| CANDIDATE_COMPENSATION : paid_range
    CANDIDATES ||--o{ CANDIDATE_DEPARTMENT_HISTORY : moved_across
    DEPARTMENTS ||--o{ CANDIDATE_DEPARTMENT_HISTORY : dept
    CANDIDATES ||--o{ CANDIDATE_SKILLS : has
    SKILLS ||--o{ CANDIDATE_SKILLS : linked_to
```

Flyway migrations (`src/main/resources/db/migration/`):
- `V1__init.sql` — core tables, constraints, indexes.
- `V2__seed_data.sql` — 8 sample candidates (7 active, 1 archived) and 12 skills.
- `V3__scalability_optimizations.sql` — optimistic locking `version` + composite indexes for keyset pagination & filtering.
- `V4__segregate_candidate_domain.sql` — adds `departments`, `candidate_whereabouts`, `candidate_compensation`, `candidate_department_history`; backfills legacy `location`/`expected_salary` & realistic department transfers; drops legacy columns from `candidates` so there is one single source of truth.

---

## Role-Based Access Control (RBAC)

All `/api/v1/**` endpoints require authentication (`HTTP Basic` for local evaluation; swap `SecurityConfig` to OAuth2/JWT in production). Unauthenticated calls return RFC 9457 `401 Unauthorized`; unauthorized access returns `403 Forbidden`.

| Capability / Resource | `INTERVIEWER` | `RECRUITER` | `HR` | `ADMIN` |
|---|---|---|---|---|
| Core profile, skills, departments, department history (read) | Yes | Yes | Yes | Yes |
| Create / update candidate profile, status, skills | — | Yes | Yes | Yes |
| Transfer candidate department (appends history row) | — | Yes | Yes | Yes |
| Create department (`POST /departments`) | — | — | Yes | Yes |
| Whereabouts (`city`, `country`, `workMode`) | — (`403`) | View & Edit *(street/postal redacted & preserved)* | **Full View & Edit** | **Full View & Edit** |
| Compensation (`currentSalary`, `expectedSalary`, `currency`, `noticePeriodDays`) | — (`403`) | — (`403`) | **Full View & Edit** | **Full View & Edit** |
| Filter by salary or full address (`addressLine`, `postalCode`) | — (`403`) | — (`403`) | Yes | Yes |
| Soft-delete (`archive`) / `restore` candidate | — (`403`) | — (`403`) | Yes | Yes |

> **Salary inference prevention:** Filtering by `minSalary`, `maxSalary`, `expectedSalary`, `currentSalary`, `addressLine`, or `postalCode` is actively blocked with `403 Forbidden` for non-HR/ADMIN roles so restricted values cannot be guessed through binary-search queries.

---

## API Endpoints

| Method | Path | Roles | Purpose |
|---|---|---|---|
| `POST` | `/api/v1/candidates` | `RECRUITER`, `HR`, `ADMIN` | Create core candidate + skills + initial department history |
| `GET` | `/api/v1/candidates/{id}` | All authenticated | View core candidate (no salary or street address) |
| `GET` | `/api/v1/candidates` | All authenticated | Search, repeatable `filterBy`, flat filters, sort, **offset or `cursor` paging** |
| `POST` | `/api/v1/candidates/search` | All authenticated | Structured JSON `filterBy` (`=`, `!=`, `contains`, `in`, `>`, `>=`, `<`, `<=`), sort, **offset or `cursor` paging** |
| `GET` | `/api/v1/candidates/cursor` *(deprecated)* | All authenticated | Backwards-compatible alias for `GET /api/v1/candidates?cursor=...` |
| `PUT` | `/api/v1/candidates/{id}` | `RECRUITER`, `HR`, `ADMIN` | Update core profile, department, and skills |
| `PATCH` | `/api/v1/candidates/{id}/status` | `RECRUITER`, `HR`, `ADMIN` | Update pipeline status (supports `expectedVersion`) |
| `DELETE` | `/api/v1/candidates/{id}` | `HR`, `ADMIN` | Soft-delete (archive) a candidate |
| `POST` | `/api/v1/candidates/{id}/restore` | `HR`, `ADMIN` | Restore an archived candidate |
| `GET` / `PUT` | `/api/v1/candidates/{id}/whereabouts` | `RECRUITER` (redacted), `HR`, `ADMIN` | Manage whereabouts & work mode (`ONSITE` / `HYBRID` / `REMOTE`) |
| `GET` / `PUT` | `/api/v1/candidates/{id}/compensation` | `HR`, `ADMIN` | Manage salary, currency, and notice period |
| `GET` | `/api/v1/candidates/{id}/department-history` | All authenticated | View current and previous department assignments |
| `POST` | `/api/v1/candidates/{id}/department-transfers` | `RECRUITER`, `HR`, `ADMIN` | Transfer candidate to a department (closes previous row atomically) |
| `GET` | `/api/v1/departments` | All authenticated | List departments |
| `POST` | `/api/v1/departments` | `HR`, `ADMIN` | Create department |
| `GET` | `/api/v1/skills` | All authenticated | Cached list of registered skills |

### `GET /api/v1/candidates` Parameters
- `q` — optional keyword search
- `filterBy` — JSON array of filter conditions (also accepts a single JSON object or compact `columnName:operation:value`). Example:
  `[{"filterBy":"Department","operation":"IN","value":["ENG","PLATFORM"]},{"filterBy":"status","operation":"=","value":"INTERVIEW"}]`
- `page` (default `0`), `size` (default `20`), `cursor` (optional keyset bookmark), `sortBy` (default `updatedAt`), `sortDir` (default `desc`)

### `filterBy` Supported Columns & Operators
- **Keys accepted:** `columnName`, `filterBy`, `column`, or `field`
- **Operators:** `=` (`eq`), `!=` (`neq`), `contains`, `in`, `>` (`gt`), `>=` (`gte`), `<` (`lt`), `<=` (`lte`)
- **Columns** (`camelCase` or `snake_case`): `id`, `firstName`, `lastName`, `email`, `phone`, `currentTitle`, `currentCompany`, `yearsExperience`, `status`, `notes`, `archived`, `createdAt`, `updatedAt`, `skills`, `department` / `currentDepartment`, `previousDepartment`, `city` / `location`, `country`, `workMode`
- **HR/ADMIN-only columns:** `expectedSalary`, `currentSalary`, `addressLine`, `postalCode`

---

## Non-Invasive Logging (Spring AOP + MDC + Logback)

- [LoggingAspect.java](./src/main/java/com/example/candidates/config/logging/LoggingAspect.java) uses `DEBUG` (`FINE`) for method/repository traces, `INFO` for concise request outcomes, `WARN` for expected `400`/`403`/`404`/`409` errors and slow calls, and `ERROR` (`SEVERE`) only for unexpected server failures.
- Strictly excludes/redacts candidate PII (names, emails, phones, addresses, salaries, notes, raw search/filter strings) and attaches a sanitized `X-Request-Id` correlation header via [RequestCorrelationFilter.java](./src/main/java/com/example/candidates/config/logging/RequestCorrelationFilter.java).
- Rolling log files are written to `logs/candidate-management.log` and `logs/candidate-management-error.log`.

---

## Scheduled Archive Cleanup (Retention Purge)

- Soft-deleting a candidate (`DELETE /api/v1/candidates/{id}`) marks `is_archived = true` and records `archived_at` — so `HR`/`ADMIN` can **restore** accidentally deleted records (`POST .../restore`) during the retention window (**30 days** default).
- [ArchivedCandidateCleanupJob.java](./src/main/java/com/example/candidates/service/scheduler/ArchivedCandidateCleanupJob.java) runs **weekly** (`0 0 2 * * SUN` UTC; override with `CLEANUP_CRON="0 0 2 1 * *"` for monthly) and permanently deletes **only** rows where `is_archived = true AND archived_at < now - retentionDays`, in small batched transactions (`CLEANUP_BATCH_SIZE=100`). Child rows cascade-delete via `ON DELETE CASCADE`.
- Controlled via `CLEANUP_ENABLED` (disabled in `TEST` profile for deterministic tests), `CLEANUP_RETENTION_DAYS`, `CLEANUP_CRON`, and `CLEANUP_BATCH_SIZE`.
- **Multi-instance note:** plain `@Scheduled` executes on every instance behind a load balancer; in multi-node production deployments, guard it with ShedLock (DB lock) or run it as a single Kubernetes CronJob.

---

## Environment Profiles (`APP_ENV`)

Switch environments cleanly via `.env` (auto-loaded via `spring.config.import: optional:file:.env[.properties]`) or shell environment variables. Templates are provided in [.env.dev.example](./.env.dev.example), [.env.test.example](./.env.test.example), and [.env.prod.example](./.env.prod.example).

| `APP_ENV` | Active Profile | Behavior |
|---|---|---|
| `DEV` *(default)* | `dev` | Local MySQL 8, Swagger UI enabled, `DEBUG` (`FINE`) AOP traces, dev-only credentials |
| `TEST` | `test` | Self-contained H2 (`MODE=MySQL`) with `V1`–`V4` Flyway migrations, Swagger UI enabled |
| `PROD` / `Production` / `PRODUCTION` | `prod` | MySQL 8 with TLS enforced, Swagger UI & `/v3/api-docs` disabled, larger pool (`20`/`5`), `INFO` logs, and [ProductionSecurityValidator.java](./src/main/java/com/example/candidates/config/security/ProductionSecurityValidator.java) fails fast if DB/role secrets are missing, `< 12` chars, or set to demo passwords |

---

## Verification

```bash
./mvnw -B test
```
Automated tests run against H2 `MODE=MySQL` with the exact same `V1`–`V4` Flyway migrations and cover unit logic, repository specs (including `currentDepartment` / `previousDepartment` subqueries), RBAC (`401`/`403`/field redaction/salary-filter block), optimistic locking, cursor pagination, AOP logging redaction, and OpenAPI docs.
