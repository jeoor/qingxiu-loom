#!/usr/bin/env bash
# Package Docker launcher: MySQL + website.
# Put the matching qingxiu-loom-<version>-database.sql in the package directory first.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "$ROOT"

NO_BROWSER=0
PORT=""
DB_FILE=""

usage() {
  cat <<'USAGE'
Usage: ./start-docker.sh [options]
  --db-file FILE  Database snapshot to import (default: qingxiu-loom-*-database.sql in this directory)
  --port PORT     Host port for the web UI (overrides WEB_PORT in .env)
  --no-browser    Do not open the browser
  -h, --help      Show this help
USAGE
}

while [ "$#" -gt 0 ]; do
  case "$1" in
    --db-file)
      [ "$#" -ge 2 ] || { echo "error: --db-file requires a value" >&2; exit 2; }
      DB_FILE="$2"
      shift 2
      ;;
    --db-file=*) DB_FILE="${1#*=}"; shift ;;
    --port)
      [ "$#" -ge 2 ] || { echo "error: --port requires a value" >&2; exit 2; }
      PORT="$2"
      shift 2
      ;;
    --port=*) PORT="${1#*=}"; shift ;;
    --no-browser) NO_BROWSER=1; shift ;;
    -h|--help) usage; exit 0 ;;
    *) echo "error: unknown option: $1" >&2; usage >&2; exit 2 ;;
  esac
done

if [ -n "$PORT" ]; then
  case "$PORT" in ''|*[!0-9]*) echo "error: --port must be a number" >&2; exit 2 ;; esac
  if [ "$PORT" -lt 1024 ] || [ "$PORT" -gt 65535 ]; then
    echo "error: --port must be between 1024 and 65535" >&2
    exit 2
  fi
fi

command -v docker >/dev/null 2>&1 || { echo "error: Docker is not installed." >&2; exit 1; }

engine_ok() { docker info >/dev/null 2>&1; }
if ! engine_ok; then
  echo "Docker engine is not running; trying to start it..."
  if docker desktop version >/dev/null 2>&1; then
    docker desktop start >/dev/null 2>&1 || true
  fi
  attempt=0
  while [ "$attempt" -lt 90 ]; do
    engine_ok && break
    sleep 2
    attempt=$((attempt + 1))
  done
fi
engine_ok || {
  echo "error: Docker engine is not available. Start Docker Desktop or the docker service, then retry." >&2
  exit 1
}

if ! docker compose version >/dev/null 2>&1; then
  echo "error: Docker Compose v2 is required (the 'docker compose' command)." >&2
  exit 1
fi

if [ -z "$DB_FILE" ]; then
  shopt -s nullglob
  candidates=(qingxiu-loom-*-database.sql)
  shopt -u nullglob
  if [ "${#candidates[@]}" -eq 0 ]; then
    echo "error: database snapshot not found. Download the matching qingxiu-loom-<version>-database.sql into this directory first." >&2
    exit 1
  fi
  if [ "${#candidates[@]}" -gt 1 ]; then
    echo "error: multiple qingxiu-loom-*-database.sql files found. Keep one or pass --db-file." >&2
    exit 1
  fi
  DB_FILE="${candidates[0]}"
fi
[ -f "$DB_FILE" ] || { echo "error: database snapshot not found: $DB_FILE" >&2; exit 1; }

if [ ! -e .env ]; then
  command -v openssl >/dev/null 2>&1 || { echo "error: openssl is required to create .env on the first run." >&2; exit 1; }
  bash deploy/docker/init-env.sh
fi

dotenv_get() {
  local key="$1" line value
  [ -f .env ] || return 0
  line="$(grep -E "^[[:space:]]*${key}[[:space:]]*=" .env 2>/dev/null | tail -n 1 || true)"
  [ -n "$line" ] || return 0
  value="${line#*=}"
  printf '%s' "$value" | sed -e 's/^[[:space:]]*//' -e 's/[[:space:]]*$//' -e 's/^"//' -e 's/"$//' -e "s/^'//" -e "s/'$//"
}

setting() {
  local key="$1" fallback="${2:-}" value
  value="$(printenv "$key" 2>/dev/null || true)"
  [ -n "$value" ] || value="$(dotenv_get "$key")"
  [ -n "$value" ] || value="$fallback"
  printf '%s' "$value"
}

[ -n "$(setting MYSQL_ROOT_PASSWORD)" ] || {
  echo "error: .env is missing MYSQL_ROOT_PASSWORD. Fix it or delete .env to regenerate." >&2
  exit 1
}
db_password="$(setting DB_PASSWORD)"
case "$db_password" in
  ''|*[!0-9a-fA-F]*) echo "error: .env DB_PASSWORD must be a 64-character hex string." >&2; exit 1 ;;
esac
[ "${#db_password}" -eq 64 ] || {
  echo "error: .env DB_PASSWORD must be a 64-character hex string." >&2
  exit 1
}

if [ -n "$PORT" ]; then
  export WEB_PORT="$PORT"
  web_port="$PORT"
else
  web_port="$(setting WEB_PORT 8080)"
  case "$web_port" in ''|*[!0-9]*) echo "error: invalid WEB_PORT in .env: $web_port" >&2; exit 1 ;; esac
fi

mkdir -p .runtime
cp -f "$DB_FILE" .runtime/init-database.sql

echo "Starting MySQL and website with Docker Compose (first run may take a few minutes)..."
if ! docker compose up -d --build --wait; then
  echo "Docker Compose failed. Check: docker compose logs db web" >&2
  exit 1
fi

URL="http://127.0.0.1:${web_port}/"
echo "Qingxiu is ready: $URL"
echo "First registered account becomes ADMIN."
echo "Stop with ./stop-docker.sh; data volumes are kept."

if [ "$NO_BROWSER" = 0 ]; then
  case "$(uname -s 2>/dev/null || echo unknown)" in
    Darwin) command -v open >/dev/null 2>&1 && open "$URL" >/dev/null 2>&1 || true ;;
    MINGW*|MSYS*|CYGWIN*) cmd.exe /c start "" "$URL" >/dev/null 2>&1 || true ;;
    *)
      if [ -n "${DISPLAY:-}" ] || [ -n "${WAYLAND_DISPLAY:-}" ]; then
        command -v xdg-open >/dev/null 2>&1 && xdg-open "$URL" >/dev/null 2>&1 || true
      fi
      ;;
  esac
fi
