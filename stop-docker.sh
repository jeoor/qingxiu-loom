#!/usr/bin/env bash
# Stop the Docker Compose stack started by start-docker.sh.
# MySQL and avatar volumes are kept; remove them manually only if you mean to delete data.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "$ROOT"

command -v docker >/dev/null 2>&1 || { echo "Docker CLI not found; nothing to stop."; exit 0; }
docker info >/dev/null 2>&1 || { echo "Docker engine is not running; nothing to stop."; exit 0; }

# Compose interpolation needs these names even for "down"; placeholders are
# only used when no real value is present in the environment.
export MYSQL_ROOT_PASSWORD="${MYSQL_ROOT_PASSWORD:-stop-only-placeholder}"
export MIGRATE_PASSWORD="${MIGRATE_PASSWORD:-stop-only-placeholder}"
export DB_PASSWORD="${DB_PASSWORD:-stop-only-placeholder}"
export AGENT_INTERNAL_TOKEN="${AGENT_INTERNAL_TOKEN:-stop-only-placeholder}"
export CHAT_ENCRYPTION_KEY="${CHAT_ENCRYPTION_KEY:-stop-only-placeholder}"
export DEEPSEEK_API_KEY="${DEEPSEEK_API_KEY:-stop-only-placeholder}"

if ! docker compose -f compose.yaml -f compose.ai.yaml down; then
  echo "docker compose down failed." >&2
  exit 1
fi
echo "Stopped. MySQL and avatar volumes are kept."
