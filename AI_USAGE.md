# AI Usage Document (`AI_USAGE.md`)

> **Note for author:** Review and adjust the tool names/workflow details below if you used additional AI assistants outside this workspace session before submitting.

---

## 1. Purpose & Approach

AI coding assistance was used as an **accelerator and reviewer** during development — not as a blind code generator. Architectural decisions, security boundaries, schema segregation, and acceptance criteria were directed and constrained by explicit engineering standards ([`.agents/skills/candidate-crud-standards/SKILL.md`](./.agents/skills/candidate-crud-standards/SKILL.md)). Every generated change was inspected, compiled, and tested before being accepted.

---

## 2. How AI Was Used

| Area | How AI Helped | Human Oversight & Review |
|---|---|---|
| **Architecture & Schema Design** | Drafted Flyway migrations (`V1`–`V10`), normalized/segregated schema (`whereabouts`, `compensation`, `department_history`, `candidate_photos`, `outbox_events`, `idempotency_keys`, `import_jobs`, `shedlock`), and ER diagrams. | Verified MySQL 8 + H2 `MODE=MySQL` compatibility, explicit `ON DELETE` rules, `CHECK` constraints, and composite indexes matching real query patterns. |
| **Backend Implementation** | Scaffolded Spring Boot 3.5 controllers, record DTOs, JPA `Specifications`, Redis cache config, JWT resource server config, ShedLock/outbox workers, bulk CSV import pipeline, and photo validation/thumbnailing. | Reviewed for constructor injection, no entity leakage, N+1 prevention (`@BatchSize` / `@EntityGraph`), SQL `LIKE` escaping, and strict RBAC enforcement (including blocking salary/address filter inference). |
| **Frontend Web Portal** | Built the zero-build static SPA (`index.html`, `styles.css`, `app.js`) with login, directory search/filtering, pagination jump, candidate details, CSV import/export modals, and profile photo upload. | Checked JS syntax (`node --check`), CSS class coverage against HTML/JS templates, and UX flows (error toasts over modal dialogs, inline validation mapping, default `yearsExperience=0`). |
| **Automated Testing & CI** | Generated JUnit 5/Mockito/Spring Boot integration tests (105 tests across 19 classes), `scripts/test-api.sh`, `scripts/test-ui.mjs` (Playwright), `.githooks/pre-commit`, and `.github/workflows/ci.yml`. | Executed tests locally and fixed real issues revealed during test runs (e.g., unique Redis cache key prefixes per test, toast z-index/popover stacking, expected 404 console noise). |
| **Documentation** | Produced and synchronized `StartUp.md`, `TECHNICAL_DESIGN.md`, `SCALABILITY.md`, `README.md`, and this document against the actual source code and git history. | Cross-checked all endpoints, env vars, migrations (`V1`–`V10`), and test counts directly against the repository files and test output. |

---

## 3. Concrete Examples of Critical Evaluation & Corrections

Several AI-assisted drafts were intentionally corrected or refactored rather than accepted as-is (observable in `git log`):

1. **Duplicate CSV Import Semantics (`8065b7e`):** Refined duplicate CSV handling to explicitly reject duplicate imports with `409 Conflict` rather than silently returning an existing job.
2. **Multipart Security Filter Resolution (`e69ede2`):** Replaced unsafe direct multipart casting with `WebUtils` resolution in `PhotoUploadSecurityFilter` so non-standard requests fail cleanly instead of throwing `ClassCastException`.
3. **Cache Isolation & Distributed Readiness (`0de8c69`, `827aa91`):** Replaced an initial local `BoundedTtlCache` with distributed `RedisCacheManager` (with `transactionAware()` and graceful MySQL fallback), and added unique Redis key prefixes across integration tests to prevent cross-test pollution.
4. **Removed Unused Consumer (`c706c7a`):** Pruned a speculative `CandidateNotificationConsumer` that added complexity without a concrete requirement.
5. **UI Modal / Toast Stacking (`cd96599`, `e71da9f`):** Fixed toast notifications hidden behind native `<dialog>` modals by switching to the Popover API and wiring explicit error toast feedback on CSV upload failures.
6. **Documentation Drift Check:** During final submission prep, caught that `README.md` and `StartUp.md` still referenced `V1`–`V4` and HTTP Basic auth even though the codebase had evolved to `V1`–`V10` and stateless JWT Bearer auth; updated both docs to match the code.

---

## 4. Verification Status (What Was & Was Not Verified)

### Verified
- **`./mvnw -B test`:** Passed **105/105** tests (0 failures, 0 errors, 0 skipped) on Java 21.0.12 using H2 `MODE=MySQL` with Flyway `V1`–`V10`, `spring-kafka-test`, and live local Redis (`redis-cli ping` → `PONG`).
- **Static UI checks:** `node --check src/main/resources/static/app.js` passed with zero syntax errors; Python CSS coverage check found `0` missing utility classes.
- **Security & dependency inspection:** Verified Spring Boot `3.5.16`, SpringDoc `2.9.1`, Flyway `flyway-mysql`, and `ProductionSecurityValidator` startup guards.

### Not Verified in This Submission-Prep Run
- **Live MySQL 8.x runtime execution:** Although `mysql` CLI is installed locally and `StartUp.md` documents the full MySQL setup, automated tests ran against H2 `MODE=MySQL` rather than a live MySQL 8 server (so MySQL-specific InnoDB locking/collation behavior should still be smoke-tested against MySQL).
- **Live Kafka & Elasticsearch clusters:** Optional integrations (`KAFKA_ENABLED=false`, `ELASTICSEARCH_ENABLED=false` by default) were verified with `spring-kafka-test` and unit mocks rather than running external Kafka/ES brokers.
- **Live `scripts/test-api.sh` / `scripts/test-ui.mjs` E2E run:** Verified statically and configured in `.github/workflows/ci.yml`, but not re-executed against a running server during this documentation pass.

---

## 5. Key Takeaways & Risks Mitigated

- **Prompt & Standard Discipline:** Supplying explicit domain rules (segregated tables, no salary filter leakage, DTO-only controllers, `ddl-auto: validate`) drastically reduced architectural drift.
- **Never Trust Unrun Code:** Compiling, running tests, and inspecting generated SQL/security filters caught subtle issues (multipart resolution, cache eviction/isolation, modal stacking, and stale docs) before submission.
