#!/usr/bin/env bash
# =============================================================================
#  Mobile AI Quality Platform - Automated Prototype Verification Script
#  macOS / Linux equivalent of test-api.ps1. Run it after ./start.sh.
#  Needs: curl, plus jq or python3 for reading JSON responses.
#
#  Usage: ./test-api.sh [base-url]     (default http://localhost:8080)
# =============================================================================
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")"

BASE_URL="${1:-http://localhost:8080}"
API="$BASE_URL/api/v1"

# json_get <field> : read a top-level (or dotted, e.g. user.email) field from stdin
json_get() {
  if command -v jq >/dev/null 2>&1; then
    jq -r ".$1 // empty"
  elif command -v python3 >/dev/null 2>&1; then
    python3 -c 'import json,sys
v=json.load(sys.stdin)
for k in sys.argv[1].split("."):
    v=v.get(k) if isinstance(v,dict) else None
print("" if v is None else v)' "$1"
  else
    echo "Install jq or python3 to run this script." >&2; exit 1
  fi
}
json_len() {
  if command -v jq >/dev/null 2>&1; then jq 'length'
  else python3 -c 'import json,sys; print(len(json.load(sys.stdin)))'; fi
}

post_json() { curl -sf -X POST "$1" -H "Content-Type: application/json" ${TOKEN:+-H "Authorization: Bearer $TOKEN"} -d "$2"; }
get_json()  { curl -sf "$1" ${TOKEN:+-H "Authorization: Bearer $TOKEN"}; }

echo "================================================================="
echo "   MOBILE AI QUALITY PLATFORM - FIRST PROTOTYPE TEST SUITE"
echo "================================================================="
echo "Target Base URL: $BASE_URL"

echo; echo "[1/11] Checking Server Health..."
if ! HEALTH=$(curl -sf "$BASE_URL/actuator/health"); then
  echo "  -> Failed to reach server. Make sure the backend is running on $BASE_URL" >&2
  exit 1
fi
echo "  -> Health Status: $(echo "$HEALTH" | json_get status)"

echo; echo "[2/11] Authenticating..."
TOKEN=""
if AUTH=$(post_json "$API/auth/login" '{"email":"admin@example.com","password":"password123"}'); then
  echo "  -> Logged in as pre-seeded admin ($(echo "$AUTH" | json_get user.email))"
else
  EMAIL="tester_$(date +%s)@example.com"
  echo "  -> Admin not found, registering new user ($EMAIL)..."
  AUTH=$(post_json "$API/auth/register" "{\"email\":\"$EMAIL\",\"displayName\":\"Prototype Tester\",\"password\":\"password123\"}")
fi
TOKEN=$(echo "$AUTH" | json_get accessToken)

echo; echo "[3/11] Creating a Mobile Project..."
PROJECT=$(post_json "$API/projects" "{\"name\":\"Automated Prototype Project $(date +%H:%M:%S)\",\"description\":\"Test project for automated UI and vulnerability scanning prototype\"}")
PROJECT_ID=$(echo "$PROJECT" | json_get id)
echo "  -> Project Created! ID: $PROJECT_ID"

echo; echo "[4/11] Listing User Projects..."
echo "  -> Total Accessible Projects: $(get_json "$API/projects" | json_len)"

echo; echo "[5/11] Registering App Version 1.0.0..."
VERSION=$(post_json "$API/projects/$PROJECT_ID/app-versions" '{"version":"1.0.0","platform":"ANDROID","packageName":"com.example.calculator","versionCode":"1"}')
VERSION_ID=$(echo "$VERSION" | json_get id)
echo "  -> App Version Registered! ID: $VERSION_ID"

echo; echo "[6/11] Uploading Sample APK Artifact..."
APK="test-data/sample-app-v1.0.0.apk"
[[ -f "$APK" ]] || ./scripts/generate-sample-apks.sh
UPLOADED=$(curl -sf -X POST "$API/projects/$PROJECT_ID/app-versions/$VERSION_ID/upload" \
  -H "Authorization: Bearer $TOKEN" -F "file=@$APK")
echo "  -> APK Uploaded Successfully!"
echo "     Artifact Ref : $(echo "$UPLOADED" | json_get artifactRef)"
echo "     SHA-256 Hash : $(echo "$UPLOADED" | json_get checksum)"
echo "     Size Bytes   : $(echo "$UPLOADED" | json_get fileSizeBytes)"

echo; echo "[7/11] Creating Automated Test Case..."
TC=$(post_json "$API/projects/$PROJECT_ID/test-cases" "{
  \"name\":\"Calculator Addition Verification\",\"category\":\"FUNCTIONAL\",\"priority\":\"HIGH\",
  \"appVersionId\":\"$VERSION_ID\",
  \"preconditions\":[\"App installed on emulator\",\"Calculator screen displayed\"],
  \"expectedResults\":[\"Display shows 8\",\"Status code 200\"],
  \"generatedBy\":\"AI_TEST_AGENT\",
  \"steps\":[
    {\"order\":1,\"action\":\"CLICK\",\"target\":\"btn_5\",\"description\":\"Tap 5\"},
    {\"order\":2,\"action\":\"CLICK\",\"target\":\"btn_plus\",\"description\":\"Tap +\"},
    {\"order\":3,\"action\":\"CLICK\",\"target\":\"btn_3\",\"description\":\"Tap 3\"},
    {\"order\":4,\"action\":\"CLICK\",\"target\":\"btn_equals\",\"description\":\"Tap =\"}]}")
TC_ID=$(echo "$TC" | json_get id)
echo "  -> Test Case Created! ID: $TC_ID"

echo; echo "[8/11] Triggering Test Execution Run..."
RUN=$(post_json "$API/test-cases/$TC_ID/test-runs" "{\"appVersionId\":\"$VERSION_ID\",\"executedBy\":\"Appium-UiAutomator2-Worker\",\"environment\":\"Pixel_7_Android_14\"}")
echo "  -> Test Run Queued! ID: $(echo "$RUN" | json_get id), Status: $(echo "$RUN" | json_get status)"

echo; echo "[9/11] Triggering CI/CD Pipeline Run..."
PIPE=$(post_json "$API/projects/$PROJECT_ID/pipeline-runs" '{"commitSha":"c7d21e89f4b301a","branch":"main","triggerType":"MANUAL"}')
echo "  -> Pipeline Run Started! ID: $(echo "$PIPE" | json_get id), Status: $(echo "$PIPE" | json_get status)"

echo; echo "[10/11] Initiating Security Vulnerability Scan..."
SCAN=$(post_json "$API/projects/$PROJECT_ID/security-scans" "{\"appVersionId\":\"$VERSION_ID\",\"scanner\":\"MOBSF\",\"scannerVersion\":\"3.9.0\",\"profile\":\"QUICK\"}")
echo "  -> Security Scan Queued! ID: $(echo "$SCAN" | json_get id), Scanner: $(echo "$SCAN" | json_get scanner)"

echo; echo "[11/11] Fetching Project Quality Dashboard..."
DASH=$(get_json "$API/projects/$PROJECT_ID/dashboard")
for f in appVersionCount testCaseCount testRunCount testRunPassedCount pipelineRunCount securityScanCount; do
  printf "     - %-20s: %s\n" "$f" "$(echo "$DASH" | json_get $f)"
done

echo
echo "================================================================="
echo "   ALL 11 PROTOTYPE CHECKS PASSED"
echo "================================================================="
echo "Swagger UI : $BASE_URL/swagger-ui.html"
echo "OpenAPI    : $BASE_URL/api-docs"
