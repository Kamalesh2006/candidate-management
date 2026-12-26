# Scalability & Growth Architecture (`SCALABILITY.md`)

This document explains what is **already built in** for large growth and the **incremental upgrades** to apply as users and records scale from thousands to millions.

---

## 1. Already Built Into This Application

| Concern                                              | Implemented Design                                                                                                                                                                                                                                             | Why It Scales                                                                                                                                                                                                                                        |
| ---------------------------------------------------- | -------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | ---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| **Deep Pagination**                                  | `GET /api/v1/candidates/cursor` keyset pagination (`updatedAt DESC, id DESC`) + `MAX_OFFSET = 10,000` guard on offset endpoint                                                                                                                                 | Offset `OFFSET 500000` scans 500k rows (`O(N)`); keyset pagination seeks straight into the composite index `(is_archived, updated_at, id)` (`O(log N)`) and skips `COUNT(*)`.                                                                        |
| **Async Side Work (Outbox + Kafka + Elasticsearch)** | Transactional Outbox (`V6__add_outbox_events.sql`, `OutboxService`, `OutboxPublisherJob`) + Kafka consumer (`candidate-search-indexer` → real `CandidateSearchIndexService` / `CandidateSearchDocument`) + DLT (`candidate.events.dlt`)                        | Candidate writes return immediately; Elasticsearch indexing runs asynchronously with zero dual-write loss, zero PII in Kafka events, and no restricted salary/address fields in ES. Gated via `KAFKA_ENABLED=true` and `ELASTICSEARCH_ENABLED=true`. |
| **Retry-Safe Writes**                                | Optional `Idempotency-Key` header on `POST /api/v1/candidates` backed by `idempotency_keys` (`V5__add_idempotency_keys.sql`, `IdempotencyService`, `IdempotencyKeyCleanupJob`)                                                                                 | Same ACID transaction as candidate creation (`INSERT IGNORE` + `FOR SHARE`): retries replay `201 Created` (`Idempotency-Replayed: true`), payload mismatches return `422`, and only `resource_id` is stored (no duplicated PII).                     |
| **Concurrent Edits**                                 | Optimistic locking (`@Version` column `candidates.version`) + optional `expectedVersion` in `PUT` / `PATCH` → `409 Conflict`                                                                                                                                   | Prevents silent lost updates when multiple recruiters edit the same candidate simultaneously without holding DB row locks across HTTP requests.                                                                                                      |
| **N+1 Query Prevention**                             | Correlated `EXISTS` subqueries for skill filters, `@BatchSize(size = 50)` for list views, `@EntityGraph` for single reads                                                                                                                                      | Constant query count per page (1 main query + 1 batched skill `IN (...)` query) with accurate DB-level pagination.                                                                                                                                   |
| **Index Alignment**                                  | Composite indexes added in `V3__scalability_optimizations.sql`: `(is_archived, updated_at, id)`, `(is_archived, status, location)`, `(is_archived, years_experience, expected_salary)`                                                                         | Matches actual filter + sort access patterns without full table scans or unnecessary filesorts.                                                                                                                                                      |
| **Read Caching**                                     | Distributed **Redis** cache (`skills`, `departments`, `candidates` by ID, `departmentHistory` by candidate ID) via `RedisCacheConfig` (`RedisCacheManager`, typed JSON serializers, non-blocking `SCAN` clears, `transactionAware()`, graceful MySQL fallback) | Globally consistent evictions across multiple app instances with zero rollback pollution and zero JVM heap bloat. `whereabouts`, `compensation`, and dynamic search are strictly uncached (`disableCreateOnMissingCache()`).                         |
| **Write & Pool Efficiency**                          | HikariCP pooling (externalized size/idle vars), `open-in-view: false`, Hibernate `jdbc.batch_size: 50`, `order_inserts`/`order_updates`                                                                                                                        | Releases DB connections immediately after transactions and reduces round trips for bulk skill inserts.                                                                                                                                               |
| **Abuse & Query Guardrails**                         | `MAX_PAGE_SIZE = 100`, `MAX_QUERY_LENGTH = 100`, `MAX_SKILL_FILTERS = 10`, whitelisted sort fields                                                                                                                                                             | Stops accidental or malicious queries from exhausting CPU, memory, or DB connections.                                                                                                                                                                |
| **Horizontal Readiness**                             | Stateless REST service, JSON response compression, graceful shutdown (`20s` drain window)                                                                                                                                                                      | Any number of app instances can run behind a load balancer and roll out without dropping in-flight requests.                                                                                                                                         |

---

## 2. Growth Roadmap by Scale Stage

### Stage A — Up to ~100k Candidates (Current Setup)

- Single **MySQL 8** primary + **1–2 Spring Boot** instances behind a load balancer.
- Keep `V1__init.sql` → `V3__scalability_optimizations.sql` indexes monitored with `EXPLAIN ANALYZE` on slow queries.
- Enable TLS (`DB_USE_SSL=true`) and move secrets to a vault/secret manager.

### Stage B — 100k to 1M+ Candidates / High Concurrency

1. **Replace Leading-Wildcard Search (`LIKE '%term%'`)**
   - Apply the MySQL `FULLTEXT` index in [docs/mysql-fulltext-upgrade.sql](./docs/mysql-fulltext-upgrade.sql) and switch `q` search to `MATCH(...) AGAINST(... IN BOOLEAN MODE)` (or introduce OpenSearch/Elasticsearch if typo-tolerance, faceting, and relevance scoring are required).
2. **Scale Redis for Multi-Node Read Traffic**
   - Redis is already wired as the sole cache layer (`RedisCacheConfig`, `spring.cache.type: redis`); enable Redis TLS (`REDIS_SSL=true` in `prod`), authentication (`REDIS_PASSWORD`), and Sentinel/Cluster as read QPS grows.
3. **Add MySQL Read Replica**
   - Route `@Transactional(readOnly = true)` search/list traffic to read replicas and keep writes on the primary.
4. **Rate Limiting & Async Workflows**
   - Add gateway/API rate limiting (e.g., Bucket4j or API gateway) and move heavy operations (bulk CSV imports, resume parsing, notifications) onto an async queue.

### Stage C — 10M+ Records / Multi-Region

- Move full-text/multi-faceted search to **OpenSearch / Elasticsearch** synced via CDC (Debezium) or outbox events.
- Archive old `is_archived = true` candidates into cold storage / partitioned history tables to keep active B-tree indexes compact in MySQL InnoDB buffer pool.
- Add structured metrics/tracing (Micrometer + Prometheus + OpenTelemetry) for p95/p99 query latency and HikariCP pool saturation alerts.
