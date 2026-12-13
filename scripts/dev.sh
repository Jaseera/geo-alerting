#!/usr/bin/env bash
# Local development: starts the API (profile "local", port 8080) and the console dev server (port 5173)
# with one command, and stops both on Ctrl+C.
#   scripts/dev.sh              build the API jar, then start both
#   scripts/dev.sh --no-build   start with the jar that is already built
# Needs: backend/.env and deploy/secrets/users.json (see README "Run locally"), a local PostgreSQL,
# and console dependencies installed once (cd console && npm ci).
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"

for f in backend/.env deploy/secrets/users.json console/node_modules; do
  [ -e "$ROOT/$f" ] || { echo "Missing $f (see README, 'Run locally')." >&2; exit 1; }
done

if [ "${1:-}" != "--no-build" ]; then
  echo "Building the API jar (tests skipped; run 'mvn verify' for those)..."
  (cd "$ROOT/backend" && mvn -q -DskipTests package)
fi
# pom.xml sets <finalName>geofence-api</finalName>: the jar has no version in its name.
JAR="$ROOT/backend/target/geofence-api.jar"
[ -f "$JAR" ] || { echo "No $JAR: run without --no-build first." >&2; exit 1; }

# Run the jar from backend/ so the local profile finds .env and ../deploy/secrets/users.json.
# A plain java process (not mvn spring-boot:run) so that Ctrl+C really stops it.
(cd "$ROOT/backend" && exec java -jar "$JAR" --spring.profiles.active=local) &
API_PID=$!
trap 'echo; echo "Stopping API..."; kill $API_PID 2>/dev/null || true' EXIT INT TERM

echo "Waiting for the API on http://localhost:8080/health ..."
for _ in $(seq 1 90); do
  if curl -fs http://localhost:8080/health >/dev/null 2>&1; then break; fi
  kill -0 $API_PID 2>/dev/null || { echo "The API stopped while starting: see its log above." >&2; exit 1; }
  sleep 1
done
curl -fs http://localhost:8080/health >/dev/null || { echo "The API did not become healthy within 90 s." >&2; exit 1; }

echo "API is up. Console: http://localhost:5173  (Ctrl+C stops both)"
cd "$ROOT/console" && npm run dev
