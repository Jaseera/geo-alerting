#!/usr/bin/env bash
# Local development: stop the running API and console, empty the local database, start both again.
#   scripts/reset-dev.sh            stop + empty DB + start (asks for confirmation)
#   scripts/reset-dev.sh --yes      same, without asking
#   scripts/reset-dev.sh --ingest   same, then replays the whole feed at max speed
# Git Bash on Windows. Deletes ALL data in the local database named in backend/.env.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
YES=false; INGEST=false
for a in "$@"; do
  case "$a" in
    --yes) YES=true ;;
    --ingest) INGEST=true; YES=true ;;
    *) echo "Unknown option $a" >&2; exit 2 ;;
  esac
done

env_val() { grep -E "^$1=" "$ROOT/backend/.env" | head -1 | cut -d= -f2-; }
DB_HOST="$(env_val DB_HOST)"; DB_PORT="$(env_val DB_PORT)"; DB_NAME="$(env_val DB_NAME)"; DB_USER="$(env_val DB_USERNAME)"
PSQL="$(command -v psql || ls -d "/c/Program Files/PostgreSQL"/*/bin/psql.exe 2>/dev/null | sort -V | tail -1)"
[ -n "$PSQL" ] || { echo "psql not found (install PostgreSQL client tools)." >&2; exit 1; }

if ! $YES; then
  read -r -p "Delete ALL data in database '${DB_NAME:-geofence}' and restart? [y/N] " ok
  [ "$ok" = "y" ] || [ "$ok" = "Y" ] || { echo "Cancelled."; exit 0; }
fi

# 1. Stop whatever listens on the API (8080), actuator (8081) and console (5173) ports.
#    /T also ends child processes (mvn spring-boot:run starts the API as a child java process).
for port in 8080 8081 5173; do
  for pid in $(netstat -ano | grep -E "[:.]$port .*LISTENING" | awk '{print $NF}' | sort -u); do
    [ "$pid" != "0" ] && taskkill //PID "$pid" //F //T >/dev/null 2>&1 && echo "Stopped port $port (pid $pid)"
  done
done
sleep 2
if netstat -ano | grep -qE "[:.](8080|5173) .*LISTENING"; then
  echo "A port is still in use; close that program and run again." >&2; exit 1
fi

# 2. Empty the database. The schema is recreated by the Flyway migrations when the API starts.
PGPASSWORD="$(env_val DB_PASSWORD)" "$PSQL" -q -v ON_ERROR_STOP=1 -h "${DB_HOST:-localhost}" -p "${DB_PORT:-5432}" \
  -U "${DB_USER:-geofence}" -d "${DB_NAME:-geofence}" -c "DROP SCHEMA public CASCADE; CREATE SCHEMA public;"
echo "Database '${DB_NAME:-geofence}' emptied."

# 3. Start API + console again (dev.sh waits for /health before starting the console).
if $INGEST; then
  (
    for _ in $(seq 1 120); do curl -fs http://localhost:8080/health >/dev/null 2>&1 && break; sleep 1; done
    sleep 3
    FEED_PASSWORD="$(python -I -c "import json,sys;print([u for u in json.load(open(sys.argv[1])) if u['role']=='INGEST'][0]['password'])" "$ROOT/deploy/secrets/users.json")" \
      python -I "$ROOT/tools/replay.py" --speed max --connections 4
    echo "Ingest finished. Reload the console page in the browser."
  ) &
fi
exec "$ROOT/scripts/dev.sh"
