#!/usr/bin/env bash
# End-to-end automated API smoke test suite against a running server.
# Usage: BASE_URL=http://localhost:8080 bash scripts/test-api.sh

set -euo pipefail

BASE_URL="${BASE_URL:-http://localhost:8080}"
ADMIN_PASS="${APP_ADMIN_PASSWORD:-admin123}"
HR_PASS="${APP_HR_PASSWORD:-hr123}"
RECRUITER_PASS="${APP_RECRUITER_PASSWORD:-recruiter123}"
INTERVIEWER_PASS="${APP_INTERVIEWER_PASSWORD:-interviewer123}"

command -v curl >/dev/null || { echo "curl is required"; exit 1; }
command -v jq >/dev/null || { echo "jq is required"; exit 1; }

PASS=0
assert_status() {
  local label="$1" expected="$2" actual="$3"
  if [[ "${actual}" != "${expected}" ]]; then
    echo "FAIL: ${label} (expected HTTP ${expected}, got ${actual})"
    exit 1
  fi
  echo "PASS: ${label} (${actual})"
  PASS=$((PASS + 1))
}

# 1. Static UI & Health
assert_status "GET /actuator/health" 200 "$(curl -s -o /dev/null -w '%{http_code}' "${BASE_URL}/actuator/health")"
assert_status "GET /index.html" 200 "$(curl -s -o /dev/null -w '%{http_code}' "${BASE_URL}/index.html")"
assert_status "GET /styles.css" 200 "$(curl -s -o /dev/null -w '%{http_code}' "${BASE_URL}/styles.css")"
assert_status "GET /app.js" 200 "$(curl -s -o /dev/null -w '%{http_code}' "${BASE_URL}/app.js")"

# 2. Auth & RBAC
assert_status "Unauthenticated /api/v1/candidates" 401 "$(curl -s -o /dev/null -w '%{http_code}' "${BASE_URL}/api/v1/candidates")"
assert_status "Invalid credentials rejected" 401 "$(curl -s -o /dev/null -w '%{http_code}' -X POST "${BASE_URL}/api/v1/auth/token" -H 'Content-Type: application/json' -d '{"username":"hr","password":"wrong"}')"

login() {
  curl -sf -X POST "${BASE_URL}/api/v1/auth/token" \
    -H 'Content-Type: application/json' \
    -d "{\"username\":\"$1\",\"password\":\"$2\"}" | jq -r '.accessToken'
}

HR_TOKEN="$(login hr "${HR_PASS}")"
RECRUITER_TOKEN="$(login recruiter "${RECRUITER_PASS}")"
INTERVIEWER_TOKEN="$(login interviewer "${INTERVIEWER_PASS}")"
ADMIN_TOKEN="$(login admin "${ADMIN_PASS}")"
[[ -n "${HR_TOKEN}" && -n "${RECRUITER_TOKEN}" && -n "${INTERVIEWER_TOKEN}" && -n "${ADMIN_TOKEN}" ]] || { echo "FAIL: token retrieval"; exit 1; }
echo "PASS: JWT tokens issued for admin/hr/recruiter/interviewer"
PASS=$((PASS + 1))

# 3. Catalog endpoints
assert_status "GET /api/v1/departments" 200 "$(curl -s -o /dev/null -w '%{http_code}' -H "Authorization: Bearer ${HR_TOKEN}" "${BASE_URL}/api/v1/departments")"
assert_status "GET /api/v1/skills" 200 "$(curl -s -o /dev/null -w '%{http_code}' -H "Authorization: Bearer ${HR_TOKEN}" "${BASE_URL}/api/v1/skills")"

# 4. Candidate CRUD + Idempotency + Default yearsExperience=0
STAMP="$(date +%s)-$$"
EMAIL="smoke-${STAMP}@example.test"
IDEMP_KEY="smoke-idemp-${STAMP}"
CREATE_BODY="$(cat <<EOF
{
  "firstName": "Smoke",
  "lastName": "Tester",
  "email": "${EMAIL}",
  "phone": "+91-9876543210",
  "currentTitle": "QA Automation Engineer",
  "currentCompany": "TestLabs",
  "currentDepartmentCode": "ENG",
  "skills": ["Java", "Playwright"]
}
EOF
)"

CREATE_RESP="$(curl -s -w '\n%{http_code}' -X POST "${BASE_URL}/api/v1/candidates" \
  -H "Authorization: Bearer ${HR_TOKEN}" \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: ${IDEMP_KEY}" \
  -d "${CREATE_BODY}")"
CREATE_CODE="$(echo "${CREATE_RESP}" | tail -n1)"
CREATE_JSON="$(echo "${CREATE_RESP}" | sed '$d')"
assert_status "POST /api/v1/candidates (default exp=0)" 201 "${CREATE_CODE}"

CAND_ID="$(echo "${CREATE_JSON}" | jq -r '.id')"
EXP_VAL="$(echo "${CREATE_JSON}" | jq -r '.yearsExperience')"
if [[ "${EXP_VAL}" != "0" && "${EXP_VAL}" != "0.0" ]]; then
  echo "FAIL: Expected default yearsExperience=0, got ${EXP_VAL}"
  exit 1
fi
echo "PASS: Default yearsExperience is ${EXP_VAL}"
PASS=$((PASS + 1))

REPLAY_HDR="$(curl -sD - -o /dev/null -X POST "${BASE_URL}/api/v1/candidates" \
  -H "Authorization: Bearer ${HR_TOKEN}" \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: ${IDEMP_KEY}" \
  -d "${CREATE_BODY}" | tr -d '\r' | grep -i '^Idempotency-Replayed:' || true)"
echo "${REPLAY_HDR}" | tr '[:upper:]' '[:lower:]' | grep -q "true" || { echo "FAIL: Expected Idempotency-Replayed: true (got: ${REPLAY_HDR})"; exit 1; }
echo "PASS: Idempotency replay header returned"
PASS=$((PASS + 1))

# Validation & Duplicate conflict
assert_status "Invalid payload returns 400" 400 "$(curl -s -o /dev/null -w '%{http_code}' -X POST "${BASE_URL}/api/v1/candidates" -H "Authorization: Bearer ${HR_TOKEN}" -H 'Content-Type: application/json' -d '{"firstName":"","email":"bad","yearsExperience":-1}')"
assert_status "Duplicate email returns 409" 409 "$(curl -s -o /dev/null -w '%{http_code}' -X POST "${BASE_URL}/api/v1/candidates" -H "Authorization: Bearer ${HR_TOKEN}" -H 'Content-Type: application/json' -d "${CREATE_BODY}")"

# Search, filterBy, structured search, update, status patch
assert_status "GET /api/v1/candidates/${CAND_ID}" 200 "$(curl -s -o /dev/null -w '%{http_code}' -H "Authorization: Bearer ${HR_TOKEN}" "${BASE_URL}/api/v1/candidates/${CAND_ID}")"
assert_status "GET /api/v1/candidates?q=Smoke" 200 "$(curl -s -o /dev/null -w '%{http_code}' -H "Authorization: Bearer ${HR_TOKEN}" "${BASE_URL}/api/v1/candidates?q=Smoke")"
assert_status "POST /api/v1/candidates/search" 200 "$(curl -s -o /dev/null -w '%{http_code}' -X POST "${BASE_URL}/api/v1/candidates/search" -H "Authorization: Bearer ${HR_TOKEN}" -H 'Content-Type: application/json' -d '{"filterBy":[{"columnName":"department","operation":"=","value":"ENG"}],"size":5}')"
assert_status "PATCH /api/v1/candidates/${CAND_ID}/status" 200 "$(curl -s -o /dev/null -w '%{http_code}' -X PATCH "${BASE_URL}/api/v1/candidates/${CAND_ID}/status" -H "Authorization: Bearer ${HR_TOKEN}" -H 'Content-Type: application/json' -d '{"status":"SCREENING"}')"
assert_status "Interviewer read-only on PATCH status" 403 "$(curl -s -o /dev/null -w '%{http_code}' -X PATCH "${BASE_URL}/api/v1/candidates/${CAND_ID}/status" -H "Authorization: Bearer ${INTERVIEWER_TOKEN}" -H 'Content-Type: application/json' -d '{"status":"HIRED"}')"

# 5. Segregated Details (Whereabouts, Compensation, Department Transfer)
assert_status "PUT whereabouts" 200 "$(curl -s -o /dev/null -w '%{http_code}' -X PUT "${BASE_URL}/api/v1/candidates/${CAND_ID}/whereabouts" -H "Authorization: Bearer ${HR_TOKEN}" -H 'Content-Type: application/json' -d '{"city":"Bengaluru","country":"India","workMode":"HYBRID","addressLine":"123 Main Rd","postalCode":"560001"}')"
assert_status "PUT compensation (HR)" 200 "$(curl -s -o /dev/null -w '%{http_code}' -X PUT "${BASE_URL}/api/v1/candidates/${CAND_ID}/compensation" -H "Authorization: Bearer ${HR_TOKEN}" -H 'Content-Type: application/json' -d '{"currentSalary":1500000,"expectedSalary":2000000,"currency":"INR","noticePeriodDays":30}')"
assert_status "GET compensation forbidden for Recruiter" 403 "$(curl -s -o /dev/null -w '%{http_code}' -H "Authorization: Bearer ${RECRUITER_TOKEN}" "${BASE_URL}/api/v1/candidates/${CAND_ID}/compensation")"
assert_status "POST department transfer" 201 "$(curl -s -o /dev/null -w '%{http_code}' -X POST "${BASE_URL}/api/v1/candidates/${CAND_ID}/department-transfers" -H "Authorization: Bearer ${HR_TOKEN}" -H 'Content-Type: application/json' -d '{"departmentCode":"PLATFORM","roleTitle":"SRE","notes":"Smoke transfer"}')"
assert_status "GET department history" 200 "$(curl -s -o /dev/null -w '%{http_code}' -H "Authorization: Bearer ${HR_TOKEN}" "${BASE_URL}/api/v1/candidates/${CAND_ID}/department-history")"

# 6. CSV Export
EXPORT_CT="$(curl -sD - -o /dev/null -H "Authorization: Bearer ${HR_TOKEN}" "${BASE_URL}/api/v1/candidates/export" | tr -d '\r' | grep -i '^Content-Type:' || true)"
echo "${EXPORT_CT}" | tr '[:upper:]' '[:lower:]' | grep -q "text/csv" || { echo "FAIL: Expected text/csv Content-Type, got ${EXPORT_CT}"; exit 1; }
echo "PASS: GET /api/v1/candidates/export returns text/csv"
PASS=$((PASS + 1))
assert_status "Recruiter forbidden from export" 403 "$(curl -s -o /dev/null -w '%{http_code}' -H "Authorization: Bearer ${RECRUITER_TOKEN}" "${BASE_URL}/api/v1/candidates/export")"

# 7. CSV Bulk Import (async background worker check)
TMP_CSV="$(mktemp -t smoke-import-XXXXXX).csv"
trap 'rm -f "${TMP_CSV}"' EXIT
printf 'firstName,lastName,email,yearsExperience,status,currentDepartmentCode,skills\nBulk,User,bulk-%s@example.test,,NEW,DATA,Python;SQL\n' "${STAMP}" > "${TMP_CSV}"
JOB_ID="$(curl -sf -X POST "${BASE_URL}/api/v1/candidates/imports" \
  -H "Authorization: Bearer ${HR_TOKEN}" \
  -F "file=@${TMP_CSV};type=text/csv" | jq -r '.id')"
[[ -n "${JOB_ID}" && "${JOB_ID}" != "null" ]] || { echo "FAIL: CSV import did not return job ID"; exit 1; }
JOB_STATUS="PENDING"
for _ in $(seq 1 15); do
  JOB_STATUS="$(curl -sf -H "Authorization: Bearer ${HR_TOKEN}" "${BASE_URL}/api/v1/candidates/imports/${JOB_ID}" | jq -r '.status')"
  if [[ "${JOB_STATUS}" == "COMPLETED" ]]; then
    break
  fi
  sleep 1
done
[[ "${JOB_STATUS}" == "COMPLETED" ]] || { echo "FAIL: Import job ${JOB_ID} ended in status ${JOB_STATUS}"; exit 1; }
echo "PASS: Async CSV bulk import job #${JOB_ID} completed"
PASS=$((PASS + 1))

# 8. Archive & Restore
assert_status "DELETE (archive) candidate" 204 "$(curl -s -o /dev/null -w '%{http_code}' -X DELETE -H "Authorization: Bearer ${HR_TOKEN}" "${BASE_URL}/api/v1/candidates/${CAND_ID}")"
assert_status "POST restore candidate" 200 "$(curl -s -o /dev/null -w '%{http_code}' -X POST -H "Authorization: Bearer ${HR_TOKEN}" "${BASE_URL}/api/v1/candidates/${CAND_ID}/restore")"
# Leave test candidate archived cleanly
assert_status "Re-archive smoke candidate" 204 "$(curl -s -o /dev/null -w '%{http_code}' -X DELETE -H "Authorization: Bearer ${ADMIN_TOKEN}" "${BASE_URL}/api/v1/candidates/${CAND_ID}")"

echo "ALL ${PASS} API SMOKE CHECKS PASSED."
