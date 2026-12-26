# Startup Guide (`StartUp.md`)

This guide lets anyone run the **Candidate Management Application** on **Windows, macOS, or Linux** with zero guesswork. No global Maven install is required — the repository bundles the Maven Wrapper (`./mvnw` / `mvnw.cmd`).

> **Only want to run & evaluate quickly?** Use **Option A (Zero-Setup Mode)** below — you only need **Java 21**. No MySQL, Redis, Docker, or `.env` setup is required.
>
> **Want to run against real MySQL 8?** Jump to **Option B (MySQL 8 Mode)**.

---

## Step 0: Check Java 21 (Required on All OSes)

Open a terminal (**Terminal** on macOS/Linux, **PowerShell** on Windows) inside the project folder and run:

```bash
java -version
```

You should see **`version "21..."`** (or newer LTS supported by Spring Boot 3.5).

If Java 21 is missing:
- **macOS:** `brew install --cask temurin@21`
- **Windows:** `winget install EclipseAdoptium.Temurin.21.JDK`
- **Linux (Ubuntu/Debian):** `sudo apt update && sudo apt install -y openjdk-21-jdk`

*(First run requires an internet connection once so Maven can download dependencies.)*

---

## Option A: Zero-Setup Quick Start (Recommended for Evaluators — No MySQL Needed)

Runs a self-contained in-memory **H2 (`MODE=MySQL`)** database executing the exact same Flyway migrations (`V1`–`V10`), preloaded with **8 sample candidates**, **6 departments**, and **12 skills**.

### macOS / Linux (`bash` / `zsh`)
```bash
chmod +x ./mvnw
APP_ENV=TEST IMPORT_ENABLED=true ./mvnw spring-boot:run
```

### Windows (PowerShell)
```powershell
$env:APP_ENV="TEST"
$env:IMPORT_ENABLED="true"
.\mvnw.cmd spring-boot:run
```

### Windows (Command Prompt / `cmd.exe`)
```cmd
set APP_ENV=TEST
set IMPORT_ENABLED=true
mvnw.cmd spring-boot:run
```

### Verify & Sign In (Option A)
Wait until you see **`Started CandidateManagementApplication`** in the console, then open:
- **Web Portal UI:** http://localhost:8080/
- **Swagger / OpenAPI UI:** http://localhost:8080/swagger-ui.html

Use these **built-in `TEST` mode credentials** (no `.env` file needed):

| Role | Username | Password | Access |
|---|---|---|---|
| **Admin** | `admin` | `test-admin-pw` | Full access (compensation, full address, archive/restore, CSV import/export, departments) |
| **HR** | `hr` | `test-hr-pw` | Full access (compensation, full address, archive/restore, CSV import/export, departments) |
| **Recruiter** | `recruiter` | `test-recruiter-pw` | Create/update candidates, department transfers, city/workMode (street/postal redacted, **no compensation**) |
| **Interviewer** | `interviewer` | `test-interviewer-pw` | Read-only core profile, skills, and department history (**no whereabouts or compensation**) |

> **Note on Redis (optional):** If Redis is not running locally, the web portal and all `/api/v1/**` endpoints **still work normally** (cache calls gracefully fall back to the database with a harmless warning log). Only `/actuator/health` may return `503 DOWN` because Spring Boot's default Redis health indicator checks `localhost:6379`.

*(To stop the app at any time, press `Ctrl + C`.)*

---

## Option B: Full Local Setup with MySQL 8 (`DEV` Mode)

### B1. Start MySQL 8

#### Quickest way — Docker (Windows / macOS / Linux)
```bash
docker run --name candidate-mysql \
  -e MYSQL_ROOT_PASSWORD=rootpass \
  -e MYSQL_DATABASE=candidate_db \
  -e MYSQL_USER=candidate_app \
  -e MYSQL_PASSWORD=change_me_local \
  -p 3306:3306 \
  -d mysql:8.4 \
  --character-set-server=utf8mb4 --collation-server=utf8mb4_0900_ai_ci
```
*(If using Docker, skip B2 and go straight to B3.)*

#### Or use a local MySQL 8 installation
- **macOS:** `brew install mysql && brew services start mysql`
- **Linux (Ubuntu/Debian):** `sudo apt install -y mysql-server && sudo systemctl start mysql`
- **Windows:** Install **MySQL Community Server 8.x** via the MySQL Installer and ensure the Windows service is running.

### B2. Create Database & User (Local MySQL Only)
Connect with `mysql -u root -p` and execute:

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

> `CREATE`, `ALTER`, `DROP`, `INDEX`, and `REFERENCES` are required for **Flyway** to run `V1`–`V10` automatically on startup. In production, run migrations with a separate migration user and grant the runtime app DML-only privileges.

### B3. Configure Environment Variables

You can either **copy the template `.env` file** *(works identically on all OSes)*:

- **macOS / Linux:** `cp .env.dev.example .env`
- **Windows (PowerShell):** `Copy-Item .env.dev.example .env`
- **Windows (`cmd.exe`):** `copy .env.dev.example .env`

*(Spring Boot auto-loads `.env` via `spring.config.import: optional:file:.env[.properties]`. Update `DB_PASSWORD` in `.env` if you chose a different password.)*

**Or export manually:**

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
export IMPORT_ENABLED=true
```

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
$env:IMPORT_ENABLED="true"
```

#### Windows (`cmd.exe`)
```cmd
set APP_ENV=DEV
set DB_HOST=localhost
set DB_PORT=3306
set DB_NAME=candidate_db
set DB_USERNAME=candidate_app
set DB_PASSWORD=change_me_local
set DB_USE_SSL=false
set SERVER_PORT=8080
set IMPORT_ENABLED=true
```

### B4. Start the Application

- **macOS / Linux:** `./mvnw spring-boot:run`
- **Windows (PowerShell):** `.\mvnw.cmd spring-boot:run`
- **Windows (`cmd.exe`):** `mvnw.cmd spring-boot:run`

### Verify & Sign In (Option B — `DEV` Credentials)
Open http://localhost:8080/ (Web Portal) or http://localhost:8080/swagger-ui.html (Swagger UI).

| Role | Username | Default Password (`DEV`) | Env Var Override |
|---|---|---|---|
| **Admin** | `admin` | `admin123` | `APP_ADMIN_PASSWORD` |
| **HR** | `hr` | `hr123` | `APP_HR_PASSWORD` |
| **Recruiter** | `recruiter` | `recruiter123` | `APP_RECRUITER_PASSWORD` |
| **Interviewer** | `interviewer` | `interviewer123` | `APP_INTERVIEWER_PASSWORD` |

> **Remember:** `Option A (TEST)` uses `test-*-pw` passwords, while `Option B (DEV)` uses `*123` passwords (unless overridden via `.env` or environment variables).

---

## Optional Services (Not Required to Run)

| Service | Default | Behavior When Not Running | Optional Docker Command |
|---|---|---|---|
| **Redis** | `localhost:6379` | App works normally (falls back to DB); only `/actuator/health` reports `503` | `docker run --name candidate-redis -d -p 6379:6379 redis:7-alpine` |
| **Apache Kafka** | `KAFKA_ENABLED=false` | Disabled; events safely stay in `outbox_events` | `docker run --name candidate-kafka -d -p 9092:9092 apache/kafka:3.9.0` |
| **Elasticsearch** | `ELASTICSEARCH_ENABLED=false` | Disabled; search runs directly via SQL | `docker run --name candidate-es -d -p 9200:9200 -e "discovery.type=single-node" -e "xpack.security.enabled=false" docker.elastic.co/elasticsearch/elasticsearch:8.17.2` |

---

## Run Automated Tests (No MySQL Required)

### Backend Unit & Integration Tests (`105` tests, H2 `MODE=MySQL` + Flyway `V1`–`V10`)
- **macOS / Linux:** `./mvnw -B test`
- **Windows (PowerShell):** `.\mvnw.cmd -B test`
- **Windows (`cmd.exe`):** `mvnw.cmd -B test`

### Live End-to-End API Smoke Suite (Server Running)
```bash
# macOS / Linux (requires curl and jq):
# For Option A (TEST), pass APP_*_PASSWORD=test-*-pw; for Option B (DEV), omit them.
BASE_URL=http://localhost:8080 bash scripts/test-api.sh
```

### Automated Playwright UI Suite (Server Running)
```bash
npm install --no-save playwright && npx playwright install chromium
# For Option A (TEST): APP_ADMIN_PASSWORD=test-admin-pw node scripts/test-ui.mjs
BASE_URL=http://localhost:8080 node scripts/test-ui.mjs
```

### Build & Run as a JAR (Optional)
```bash
# macOS / Linux
./mvnw clean package -DskipTests
APP_ENV=TEST IMPORT_ENABLED=true java -jar target/candidate-management-1.0.0.jar
```

---

## Environment Profiles (`APP_ENV`)

| `APP_ENV` | Profile | Database | Swagger UI | Log Level | Secrets Policy |
|---|---|---|---|---|---|
| **`TEST`** | `test` | Embedded H2 (`MODE=MySQL`) | Enabled | `INFO` | Built-in `test-*-pw` defaults |
| **`DEV`** *(default)* | `dev` | Local MySQL 8 | Enabled | `DEBUG` (`FINE`) | Dev `*123` defaults allowed |
| **`PROD` / `PRODUCTION`** | `prod` | MySQL 8 (TLS required) | **Disabled** | `INFO` (`root: WARN`, JSON stdout) | **Fail-fast** if missing, `< 12` chars (`JWT_SECRET` `< 32`), or demo defaults |

Templates are provided in [`.env.test.example`](./.env.test.example), [`.env.dev.example`](./.env.dev.example), and [`.env.prod.example`](./.env.prod.example). *(Never commit a real `.env` file.)*

---

## Quick API Test (JWT Bearer Auth)

In **Swagger UI** (http://localhost:8080/swagger-ui.html):
1. Call **`POST /api/v1/auth/token`** with `{"username":"hr","password":"test-hr-pw"}` (Option A) or `"hr123"` (Option B).
2. Copy the returned `accessToken`.
3. Click **Authorize** at the top right, paste the token, and call any endpoint!

Or via terminal (**macOS / Linux**, requires `jq`):
```bash
# Swap "test-hr-pw" for "hr123" if running Option B (DEV/MySQL)
HR_TOKEN=$(curl -s -X POST http://localhost:8080/api/v1/auth/token \
  -H "Content-Type: application/json" \
  -d '{"username":"hr","password":"test-hr-pw"}' | jq -r '.accessToken')

curl -H "Authorization: Bearer $HR_TOKEN" "http://localhost:8080/api/v1/candidates?page=0&size=10"
```

---

## Optional: Deploy to Render (Free Demo Hosting)

The repository includes [`Dockerfile`](./Dockerfile), [`.dockerignore`](./.dockerignore), and [`render.yaml`](./render.yaml) tuned for Render's 512 MB RAM free tier (`APP_ENV=TEST`, `IMPORT_ENABLED=true`, `REDIS_HEALTH_ENABLED=false`, `-Xmx300m`).

1. Push the repository to GitHub.
2. In Render Dashboard, click **New → Blueprint** and select this repository.
3. Enter your chosen passwords when prompted for `APP_ADMIN_PASSWORD`, `APP_HR_PASSWORD`, `APP_RECRUITER_PASSWORD`, and `APP_INTERVIEWER_PASSWORD` (`JWT_SECRET` is auto-generated).
4. Wait for the health check (`/actuator/health`) to turn green and share the generated `https://...onrender.com` URL.

> Free-tier services sleep after ~15 minutes of inactivity (~30–60s cold start) and in-memory H2 data resets on restart/sleep. For persistent storage, attach a managed MySQL 8 database and switch `APP_ENV=PROD` with TLS (`DB_USE_SSL=true`).

---

## Troubleshooting (Windows / macOS / Linux)

| Problem | Fix |
|---|---|
| **`Port 8080 already in use`** | Set `SERVER_PORT=8081` (PowerShell: `$env:SERVER_PORT="8081"`; bash: `export SERVER_PORT=8081`) and open `http://localhost:8081/`. |
| **Login fails with `401 Unauthorized`** | Match the password to your active mode: `test-admin-pw` / `test-hr-pw` for **Option A (`TEST`)**, `admin123` / `hr123` for **Option B (`DEV`)**, or check your `.env` file. |
| **Wrong Java version / `Unsupported class file major version`** | Install **JDK 21** and set `JAVA_HOME`: macOS `export JAVA_HOME=$(/usr/libexec/java_home -v 21)`, PowerShell `$env:JAVA_HOME="C:\Program Files\Eclipse Adoptium\jdk-21..."`. |
| **`Permission denied: ./mvnw` (macOS/Linux)** | Run `chmod +x ./mvnw` once. |
| **`curl` fails weirdly in Windows PowerShell** | PowerShell aliases `curl` to `Invoke-WebRequest`. Use **`curl.exe`** instead of `curl`, or use **Swagger UI** / the **Web Portal UI** in your browser. |
| **`.env` file leftover from a previous run** | If you switched between Option A and Option B, delete or update `.env` — Spring Boot loads `.env` automatically and it overrides shell defaults unless explicitly overridden. |
| **`Communications link failure` (MySQL mode)** | Verify MySQL is running (`docker ps`, `brew services list`, or Windows Services) and `DB_HOST` / `DB_PORT` are correct — or switch to **Option A (`TEST`)**. |
| **`Access denied for user 'candidate_app'`** | Confirm `DB_USERNAME` and `DB_PASSWORD` match the user created in **B2**. If connecting from Docker/remote host, create `'candidate_app'@'%'`. |
| **`/actuator/health` returns `503` without Redis** | Expected when Redis isn't running locally unless you set `REDIS_HEALTH_ENABLED=false`. The Web Portal and `/api/v1/**` API still work normally. Start Redis with Docker (see Optional Services) if you want `UP`. |
| **CSV bulk import stays in `PENDING`** | Ensure `IMPORT_ENABLED=true` is set (required in `TEST` mode; enabled by default in `DEV`/`PROD`). |
| **Flyway `Validate failed` after modifying a migration** | Never edit already-applied migrations; add a new `V11__...sql`. For a disposable local DB, drop and recreate `candidate_db`. |
| **Application logs location** | Check `logs/candidate-management.log` and `logs/candidate-management-error.log` (override with `LOG_PATH`). |
