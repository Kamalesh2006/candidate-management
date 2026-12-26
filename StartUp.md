# Candidate Management API — Startup Guide (`StartUp.md`)

This guide gets the application running on a fresh laptop with **Java 21** and **MySQL 8.x** (or standalone **H2** via `APP_ENV=TEST` if you want to explore the UI and API immediately without installing MySQL).
No global Maven installation is required — the project bundles the Maven Wrapper (`./mvnw` / `mvnw.cmd`).

---

## 1. Prerequisites

| Tool | Required Version | Check Command |
|---|---|---|
| **Java (JDK)** | **21 LTS** (recommended) | `java -version` |
| **MySQL Server** | **8.0+** | `mysql --version` |
| **Redis Server** | **6.0+** *(optional locally — app falls back to MySQL if unreachable)* | `redis-cli ping` |
| **Apache Kafka** | **3.6+ (KRaft)** *(optional — set `KAFKA_ENABLED=true` to relay outbox events)* | `docker ps` |
| **Elasticsearch** | **8.x** *(optional — set `ELASTICSEARCH_ENABLED=true` to sync search index)* | `curl http://localhost:9200` |
| **Internet** *(first run only)* | Downloads Maven & dependencies once | — |

> **Optional Docker alternative:** If you have Docker instead of a local MySQL install, you can start MySQL 8 with:
> ```bash
> docker run --name candidate-mysql \
>   -e MYSQL_ROOT_PASSWORD=rootpass \
>   -e MYSQL_DATABASE=candidate_db \
>   -e MYSQL_USER=candidate_app \
>   -e MYSQL_PASSWORD=change_me_local \
>   -p 3306:3306 \
>   -d mysql:8.4 \
>   --character-set-server=utf8mb4 --collation-server=utf8mb4_0900_ai_ci
> ```
> If you use this Docker command, skip Section 2 and go straight to Section 3.

---

## 2. Create the MySQL Database & User

Connect to MySQL as an admin user (`mysql -u root -p`) and run:

```sql
CREATE DATABASE IF NOT EXISTS candidate_db
  CHARACTER SET utf8mb4
  COLLATE utf8mb4_0900_ai_ci;

CREATE USER IF NOT EXISTS 'candidate_app'@'localhost'
  IDENTIFIED BY 'change_me_local';

GRANT SELECT, INSERT, UPDATE, DELETE,
      CREATE, ALTER, DROP, INDEX, REFERENCES
  ON candidate_db.* TO 'candidate_app'@'localhost';

FLUSH PRIVILEGES;
```

> **Note:** `CREATE`, `ALTER`, `DROP`, `INDEX`, and `REFERENCES` are needed so **Flyway** can create and migrate the schema (`V1`–`V10`) automatically on startup. For production, run Flyway with a separate migration user and give the runtime app user DML-only permissions.

---

## 3. Choose Environment (`DEV` / `TEST` / `PRODUCTION`)

Spring Boot automatically loads a local `.env` file via `spring.config.import: optional:file:.env[.properties]`. Copy the template that matches your target environment:

| `APP_ENV` value | Spring Profile | Database | Swagger UI | Log Level | Secrets Policy |
|---|---|---|---|---|---|
| **`DEV`** *(default)* | `dev` | Local MySQL 8 | Enabled | `DEBUG` (`FINE`) | Dev defaults allowed |
| **`TEST`** | `test` | Embedded H2 (`MODE=MySQL`) | Enabled | `INFO` | Test defaults allowed |
| **`PROD` / `PRODUCTION`** | `prod` | MySQL 8 (TLS required) | **Disabled** | `INFO` (`root: WARN`) | **Fail-fast** if missing, `<12` chars, or demo defaults |

*(Profile groups accept `DEV`, `TEST`, `PROD`, `PRODUCTION`, `Production`, or lowercase equivalents.)*

### Quick Setup via `.env`
```bash
# Pick one:
cp .env.dev.example .env    # local MySQL development
cp .env.test.example .env   # standalone H2 (no MySQL required)
cp .env.prod.example .env   # production (replace ALL secrets with strong >= 12 char values!)
```

### Or Export Directly in Your Terminal

#### macOS / Linux (`bash` / `zsh`)
```bash
export APP_ENV=DEV
export DB_HOST=localhost
export DB_PORT=3306
export DB_NAME=candidate_db
export DB_USERNAME=candidate_app
export DB_PASSWORD=change_me_local
export DB_USE_SSL=false
export SERVER_PORT=8080
export REDIS_HOST=localhost
export REDIS_PORT=6379
export REDIS_PASSWORD=
export REDIS_KEY_PREFIX=candidate-mgmt:
# Optional: bulk CSV import worker & profile photo limits
export IMPORT_ENABLED=true
export PHOTO_MAX_BYTES=2097152
# Optional Kafka async side-effect relay (events are always safely queued in outbox_events)
export KAFKA_ENABLED=false
export KAFKA_BOOTSTRAP_SERVERS=localhost:9092
```

> **Optional Elasticsearch via Docker (single-node dev):**
> ```bash
> docker run --name candidate-es -d -p 9200:9200 \
>   -e "discovery.type=single-node" -e "xpack.security.enabled=false" \
>   docker.elastic.co/elasticsearch/elasticsearch:8.17.2
> export ELASTICSEARCH_ENABLED=true
> export ELASTICSEARCH_URIS=http://localhost:9200
> ```

### Stateless JWT Authentication
Exchange configured credentials (`admin`, `hr`, `recruiter`, `interviewer`) **once** for a signed HS256 Bearer token:
```bash
TOKEN=$(curl -s -X POST http://localhost:8080/api/v1/auth/token \
  -H "Content-Type: application/json" \
  -d '{"username":"hr","password":"hr123"}' | jq -r '.accessToken')

curl -H "Authorization: Bearer $TOKEN" http://localhost:8080/api/v1/candidates
```
*(In `PRODUCTION`, set a strong `JWT_SECRET` of at least 32 characters; startup fails fast if missing or set to a dev default.)*

> **Optional Kafka via Docker (single-node KRaft, no ZooKeeper):**
> ```bash
> docker run --name candidate-kafka -d -p 9092:9092 apache/kafka:3.9.0
> export KAFKA_ENABLED=true
> export KAFKA_BOOTSTRAP_SERVERS=localhost:9092
> ```

#### Windows (PowerShell)
```powershell
$env:APP_ENV="DEV"
$env:DB_HOST="localhost"
$env:DB_PORT="3306"
$env:DB_NAME="candidate_db"
$env:DB_USERNAME="candidate_app"
$env:DB_PASSWORD="change_me_local"
$env:DB_USE_SSL="false"
$env:SERVER_PORT="8080"
```

---

## 4. Run Automated Tests (No MySQL Required)

Automated tests run against an embedded H2 database configured in `MODE=MySQL` with the exact same Flyway migrations (`V1`–`V10`).

### macOS / Linux
```bash
./mvnw -B test
```

### Windows
```powershell
.\mvnw.cmd -B test
```

---

## 5. Start the Application

On first startup, Flyway automatically runs **`V1`–`V10`**, creating:
- Core & segregated tables: `candidates`, `departments`, `candidate_whereabouts`, `candidate_compensation`, `candidate_department_history`, `skills`, `candidate_skills`
- Operational tables: `idempotency_keys`, `outbox_events`, `shedlock`, `import_jobs`, `import_job_files`, `import_job_errors`, `candidate_photos`, `candidate_photo_thumbnails`
- Seed data (`V2` + `V4`): 8 sample candidates (7 active + 1 archived), 6 departments, and 12 skills

Hibernate runs with `ddl-auto: validate`, so it verifies the Java entities match the schema without modifying tables.

### Option A: Run with MySQL 8 (`DEV` — Default)
```bash
./mvnw spring-boot:run
```
*(Windows PowerShell: `.\mvnw.cmd spring-boot:run`)*

### Option B: Run Standalone Without MySQL (`TEST` / H2 Mode)
```bash
APP_ENV=TEST IMPORT_ENABLED=true ./mvnw spring-boot:run
```

### Build & Run as a JAR (Optional)
```bash
./mvnw clean package -DskipTests
java -jar target/candidate-management-1.0.0.jar
```

---

## 6. Verify It Is Running

- **Web Portal UI:** http://localhost:8080/ *(SPA routes `/candidates/list` and `/candidates/{id}/details` supported)*
- **Health check:** http://localhost:8080/actuator/health → `{"status":"UP"}` *(public)*
- **Swagger / OpenAPI UI:** http://localhost:8080/swagger-ui.html *(public — fetch a token from `POST /api/v1/auth/token`, then click **Authorize** and paste the JWT Bearer token)*
- **OpenAPI JSON spec:** http://localhost:8080/v3/api-docs *(public)*
- **Application logs:** `logs/candidate-management.log` (all logs) and `logs/candidate-management-error.log` (`WARN`/`ERROR` only); override directory via `LOG_PATH` and slow-call threshold via `LOG_SLOW_THRESHOLD_MS` (default `500` ms). Log levels follow `DEBUG` (`FINE`) for entry/exit & DB traces, `INFO` for request outcomes, `WARN` for client errors (`400`/`403`/`404`/`409`) & slow calls, and `ERROR` (`SEVERE`) for unexpected server failures.

### Demo RBAC Accounts (Override via Env Vars!)

| Username | Default Password (dev only) | Env Var | Role & Scope |
|---|---|---|---|
| `admin` | `admin123` | `APP_ADMIN_PASSWORD` | Full access including compensation, full address, archive/restore, departments |
| `hr` | `hr123` | `APP_HR_PASSWORD` | Full access including compensation, full address, archive/restore, departments |
| `recruiter` | `recruiter123` | `APP_RECRUITER_PASSWORD` | Create/update candidates, department transfers, city/workMode whereabouts (street/postal redacted, **no compensation**) |
| `interviewer` | `interviewer123` | `APP_INTERVIEWER_PASSWORD` | Read-only core profile, skills, and department history (**no whereabouts or compensation**) |

---

## 7. Quick `curl` Verification Commands (JWT Bearer Auth)

> First obtain tokens once (requires `jq`):
> ```bash
> HR_TOKEN=$(curl -s -X POST http://localhost:8080/api/v1/auth/token \
>   -H "Content-Type: application/json" \
>   -d '{"username":"hr","password":"hr123"}' | jq -r '.accessToken')
>
> RECRUITER_TOKEN=$(curl -s -X POST http://localhost:8080/api/v1/auth/token \
>   -H "Content-Type: application/json" \
>   -d '{"username":"recruiter","password":"recruiter123"}' | jq -r '.accessToken')
> ```

### List active candidates (authenticated)
```bash
curl -H "Authorization: Bearer $HR_TOKEN" "http://localhost:8080/api/v1/candidates?page=0&size=10&sortBy=updatedAt&sortDir=desc"
```

### Unified JSON `filterBy` + cursor pagination (`GET` or `POST /search`)
```bash
# Filter by Department IN + sort + size; grab 'nextCursor' from the response:
curl -G -H "Authorization: Bearer $HR_TOKEN" "http://localhost:8080/api/v1/candidates" \
  --data-urlencode 'filterBy=[{"filterBy":"Department","operation":"IN","value":["ENG","PLATFORM"]}]' \
  --data-urlencode "sortBy=yearsExperience" --data-urlencode "sortDir=desc" --data-urlencode "size=2"

# Pass nextCursor back with the SAME sortBy/sortDir to skip COUNT(*) and OFFSET:
curl -G -H "Authorization: Bearer $HR_TOKEN" "http://localhost:8080/api/v1/candidates" \
  --data-urlencode 'filterBy=[{"filterBy":"Department","operation":"IN","value":["ENG","PLATFORM"]}]' \
  --data-urlencode "sortBy=yearsExperience" --data-urlencode "sortDir=desc" --data-urlencode "size=2" \
  --data-urlencode "cursor=<nextCursor>"
```

### Segregated RBAC checks (`403` for recruiter on salary, redacted address)
```bash
# Allowed (street/postal fields redacted for recruiter):
curl -H "Authorization: Bearer $RECRUITER_TOKEN" "http://localhost:8080/api/v1/candidates/1/whereabouts"

# Returns 403 Forbidden for recruiter:
curl -i -H "Authorization: Bearer $RECRUITER_TOKEN" "http://localhost:8080/api/v1/candidates/1/compensation"
curl -i -G -H "Authorization: Bearer $RECRUITER_TOKEN" "http://localhost:8080/api/v1/candidates" \
  --data-urlencode 'filterBy=[{"filterBy":"expectedSalary","operation":">=","value":2000000}]'

# Allowed for HR:
curl -H "Authorization: Bearer $HR_TOKEN" "http://localhost:8080/api/v1/candidates/1/compensation"
curl -H "Authorization: Bearer $HR_TOKEN" "http://localhost:8080/api/v1/candidates/1/department-history"
```

### Structured `filterBy` including previous department & compensation (`HR` / `ADMIN`)
```bash
curl -H "Authorization: Bearer $HR_TOKEN" -X POST http://localhost:8080/api/v1/candidates/search \
  -H "Content-Type: application/json" \
  -d '{
    "search": "java",
    "filterBy": [
      { "columnName": "previousDepartment", "operation": "=", "value": "PLATFORM" },
      { "columnName": "expectedSalary", "operation": ">=", "value": 2500000 },
      { "columnName": "city", "operation": "contains", "value": "beng" },
      { "columnName": "workMode", "operation": "in", "value": ["HYBRID", "REMOTE"] }
    ],
    "sort": [{ "field": "yearsExperience", "direction": "DESC" }],
    "page": 0,
    "size": 10
  }'
```

### Transfer a candidate to a new department
```bash
curl -H "Authorization: Bearer $RECRUITER_TOKEN" -X POST http://localhost:8080/api/v1/candidates/1/department-transfers \
  -H "Content-Type: application/json" \
  -d '{
    "departmentCode": "PLATFORM",
    "roleTitle": "Staff Platform Engineer",
    "effectiveDate": "2026-12-25",
    "notes": "Cross-team internal transfer"
  }'
```

### Create a candidate (`RECRUITER` / `HR` / `ADMIN`)
```bash
curl -H "Authorization: Bearer $HR_TOKEN" -X POST http://localhost:8080/api/v1/candidates \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: create-dev-sharma-001" \
  -d '{
    "firstName": "Dev",
    "lastName": "Sharma",
    "email": "dev.sharma@example.com",
    "phone": "+91-9811122233",
    "currentTitle": "Java Engineer",
    "currentCompany": "CloudCore",
    "yearsExperience": 5.0,
    "status": "SCREENING",
    "currentDepartmentCode": "ENG",
    "resumeUrl": "https://example.com/resumes/dev-sharma.pdf",
    "notes": "Strong Spring Boot and MySQL background.",
    "skills": ["Java", "Spring Boot", "MySQL"]
  }'
```

### Update whereabouts & compensation (separate restricted endpoints)
```bash
curl -H "Authorization: Bearer $HR_TOKEN" -X PUT http://localhost:8080/api/v1/candidates/9/whereabouts \
  -H "Content-Type: application/json" \
  -d '{"addressLine":"42 MG Road","city":"Bengaluru","state":"Karnataka","country":"India","postalCode":"560001","workMode":"HYBRID","preferredLocation":"Bengaluru"}'

curl -H "Authorization: Bearer $HR_TOKEN" -X PUT http://localhost:8080/api/v1/candidates/9/compensation \
  -H "Content-Type: application/json" \
  -d '{"currentSalary":2000000.00,"expectedSalary":2500000.00,"currency":"INR","noticePeriodDays":60}'
```

### Upload profile photo & fetch thumbnail
```bash
curl -H "Authorization: Bearer $HR_TOKEN" -X PUT http://localhost:8080/api/v1/candidates/1/photo \
  -F "file=@/path/to/photo.png;type=image/png"
curl -H "Authorization: Bearer $HR_TOKEN" http://localhost:8080/api/v1/candidates/1/photo/thumbnail --output thumb.jpg
```

### Export CSV & Bulk Import CSV (`HR` / `ADMIN` only)
```bash
curl -H "Authorization: Bearer $HR_TOKEN" "http://localhost:8080/api/v1/candidates/export" -o candidates.csv
curl -H "Authorization: Bearer $HR_TOKEN" -X POST http://localhost:8080/api/v1/candidates/imports \
  -F "file=@docs/sample-candidates-100.csv;type=text/csv"
```

### Soft-delete (archive) and restore (`HR` / `ADMIN` only)
```bash
curl -H "Authorization: Bearer $HR_TOKEN" -X DELETE http://localhost:8080/api/v1/candidates/9
curl -H "Authorization: Bearer $HR_TOKEN" "http://localhost:8080/api/v1/candidates/9?includeArchived=true"
curl -H "Authorization: Bearer $HR_TOKEN" -X POST http://localhost:8080/api/v1/candidates/9/restore
```

---

## 8. Automated API/UI Testing, Pre-Commit Hook & CI/CD

### Enable the Smart Pre-Commit Hook (Once per Clone)
Runs targeted Maven unit/integration tests for whichever API/module you staged (plus JS/CSS checks for static UI changes), blocking commits on any failure:
```bash
git config core.hooksPath .githooks
```

### Live API Smoke Suite (Zero Extra Dependencies)
Tests every endpoint against a running server (auth/RBAC, CRUD, idempotency replay, validation, search/filter, whereabouts, compensation, department transfers, CSV export, async CSV bulk import, archive/restore):
```bash
BASE_URL=http://localhost:8080 bash scripts/test-api.sh
```

### Automated UI Suite (Playwright)
```bash
npm install --no-save playwright && npx playwright install chromium
BASE_URL=http://localhost:8080 node scripts/test-ui.mjs
```

### CI Pipeline
[ci.yml](.github/workflows/ci.yml) runs on every push and pull request to `main`/`master`:
1. **`backend-and-static`:** JS syntax check, CSS utility class coverage check, and `./mvnw -B test`.
2. **`e2e-api-and-ui`:** Boots the app in `APP_ENV=TEST IMPORT_ENABLED=true`, runs `scripts/test-api.sh`, and runs `scripts/test-ui.mjs` in headless Chromium.

---

## 9. Troubleshooting

| Symptom | Fix |
|---|---|
| `Communications link failure` | Ensure MySQL is running (`brew services start mysql`, `sudo systemctl start mysql`, or Docker) and check `DB_HOST` / `DB_PORT`. |
| `Access denied for user 'candidate_app'` | Confirm `DB_USERNAME` / `DB_PASSWORD` match the user created in Section 2. If connecting from Docker/remote host, create `'candidate_app'@'%'`. |
| `Public Key Retrieval is not allowed` | Already handled by `allowPublicKeyRetrieval=true` in `application.yml` for local MySQL 8 SSL-off connections. Set `DB_USE_SSL=true` in production. |
| `Port 8080 already in use` | Export `SERVER_PORT=8081` before running. |
| `Unsupported class file major version` or wrong Java | Point `JAVA_HOME` to JDK 21 (e.g., `export JAVA_HOME=$(/usr/libexec/java_home -v 21)` on macOS). |
| `Permission denied: ./mvnw` | Run `chmod +x mvnw` once. |
| Flyway `Validate failed` after editing an old SQL migration | Do **not** edit already-applied migrations; add a new `V11__...sql`. For a disposable local DB, drop and recreate `candidate_db`. |
