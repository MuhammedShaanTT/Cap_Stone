#!/usr/bin/env bash
# =============================================================================
#  Mobile AI Quality Platform - macOS / Linux Startup Script
#  (Equivalent of start.ps1 / start.bat)
# =============================================================================
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")"

echo "================================================================="
echo "   STARTING MOBILE AI QUALITY PLATFORM"
echo "================================================================="

echo
echo "[1/2] Verifying MongoDB..."
if (exec 3<>/dev/tcp/127.0.0.1/27017) 2>/dev/null; then
  echo "  -> MongoDB is running on localhost:27017"
else
  echo "  -> External MongoDB is not detected on localhost:27017."
  echo "  -> The embedded in-memory MongoDB will start inside the JVM instead."
fi

echo
echo "[2/2] Launching Spring Boot Platform..."
echo "  URL       : http://localhost:8080"
echo "  Swagger UI: http://localhost:8080/swagger-ui.html"
echo "  Health    : http://localhost:8080/actuator/health"
echo "  Dev Server: cd frontend && npm run dev (Vite hot reload on http://localhost:3000)"
echo

JAR="backend/target/platform-0.1.0-SNAPSHOT.jar"
if [[ -f "$JAR" ]]; then
  exec java -jar "$JAR"
else
  cd backend
  exec mvn spring-boot:run
fi
