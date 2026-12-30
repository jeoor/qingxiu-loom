#!/usr/bin/env bash
# Stop the package Docker stack (MySQL + website). Data volumes are kept.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "$ROOT"

command -v docker >/dev/null 2>&1 || { echo "Docker CLI not found; nothing to stop."; exit 0; }
docker info >/dev/null 2>&1 || { echo "Docker engine is not running; nothing to stop."; exit 0; }

export MYSQL_ROOT_PASSWORD="${MYSQL_ROOT_PASSWORD:-stop-only-placeholder}"
export DB_PASSWORD="${DB_PASSWORD:-stop-only-placeholder}"

if ! docker compose down; then
  echo "docker compose down failed." >&2
  exit 1
fi
echo "Stopped. MySQL and avatar volumes are kept."
