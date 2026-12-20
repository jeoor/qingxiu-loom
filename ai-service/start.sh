#!/usr/bin/env bash
# Qingxiu AI service launcher for Unix / macOS / Linux (mirrors ai-service/start.ps1).
# Reads config/local.properties (environment variables take priority), starts Node in the
# background and waits for /health. Secrets are exported to the child process only; they are
# never printed or placed on the command line.
#
# Usage: ./ai-service/start.sh [--help]
# Environment: QINGXIU_RUNTIME_DIR overrides the .runtime state/log directory (used by tests).
# Requires: Node >= 22.19.0 (see ai-service/package.json), ai-service/node_modules installed.

set -u
LC_ALL=C

AI_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT="$(cd "$AI_DIR/.." && pwd)"
CONFIG="$ROOT/config/local.properties"
RUNTIME="${QINGXIU_RUNTIME_DIR:-$ROOT/.runtime}"
case "$RUNTIME" in
  /*|[A-Za-z]:/*|[A-Za-z]:\\*) ;;
  *) RUNTIME="$ROOT/$RUNTIME" ;;
esac
PID_FILE="$RUNTIME/ai.pid"

err() { printf '[ERROR] %s\n' "$*" >&2; }
info() { printf '%s\n' "$*"; }
warn() { printf '[WARN] %s\n' "$*" >&2; }

if [ "${1:-}" = "--help" ] || [ "${1:-}" = "-h" ]; then
  cat <<'USAGE'
Usage: ./ai-service/start.sh

Starts the Qingxiu AI service (Node/Pi 1.8.0 + DeepSeek) in the background.
Configuration is read from config/local.properties or environment variables:
  DEEPSEEK_API_KEY (required), AGENT_INTERNAL_TOKEN (required), DEEPSEEK_MODEL (default deepseek-flash),
  DEEPSEEK_BASE_URL, AI_PORT or AGENT_PORT (default 8787), PORT (Java URL, default 8080),
  AGENT_JAVA_URL (optional override), PI_SERVICE_URL on the Java side must use the same port.
An already-running service on the configured port is reused. Stop with ./stop.sh on Unix.
USAGE
  exit 0
fi

if [ "$#" -gt 0 ]; then err "unexpected argument: $1 (try --help)"; exit 2; fi

cfg_get() {
  local key="$1" envval
  envval="$(printenv "$key" 2>/dev/null || true)"
  if [ -n "$envval" ]; then printf '%s' "$envval"; return; fi
  if [ -f "$CONFIG" ]; then
    sed -n "s/^[[:space:]]*${key}[[:space:]]*=[[:space:]]*//p" "$CONFIG" | tail -n 1 | sed -e 's/[[:space:]]*$//' -e 's/^"//' -e 's/"$//'
  fi
}

if [ ! -f "$CONFIG" ] && [ -z "$(cfg_get DEEPSEEK_API_KEY)" ]; then
  err "Missing config/local.properties and no DEEPSEEK_API_KEY in the environment."
  exit 1
fi

DEEPSEEK_API_KEY_VAL="$(cfg_get DEEPSEEK_API_KEY)"
AGENT_INTERNAL_TOKEN_VAL="$(cfg_get AGENT_INTERNAL_TOKEN)"
for pair in "DEEPSEEK_API_KEY:$DEEPSEEK_API_KEY_VAL" "AGENT_INTERNAL_TOKEN:$AGENT_INTERNAL_TOKEN_VAL"; do
  key="${pair%%:*}"
  val="${pair#*:}"
  if [ -z "$val" ]; then
    err "Missing $key in config/local.properties (or environment)."
    exit 1
  fi
done
unset pair key val

NODE="$(command -v node 2>/dev/null || true)"
[ -n "$NODE" ] || { err "Node.js is required for the AI service (install Node >= 22.19.0)."; exit 1; }

REQUIRED_NODE="$(sed -n 's/.*"node"[[:space:]]*:[[:space:]]*">=\([0-9][0-9.]*\)".*/\1/p' "$AI_DIR/package.json" 2>/dev/null | head -n 1)"
[ -n "$REQUIRED_NODE" ] || REQUIRED_NODE="22.19.0"
NODE_VER="$("$NODE" -v 2>/dev/null | tr -d 'v')"
node_ok="$("$NODE" -e 'const [a,b,c]=process.versions.node.split(".").map(Number); const [x,y,z]="'"$REQUIRED_NODE"'".split(".").map(Number); process.exit((a>x||(a===x&&(b>y||(b===y&&c>=z))))?0:1)' 2>/dev/null && echo yes || echo no)"
if [ "$node_ok" != "yes" ]; then
  err "Node.js v$NODE_VER is too old; ai-service requires >= $REQUIRED_NODE (see ai-service/package.json)."
  exit 1
fi

if [ ! -d "$AI_DIR/node_modules" ]; then
  err "ai-service/node_modules is missing. Run: cd ai-service && npm ci"
  exit 1
fi

AGENT_PORT_VAL="${AGENT_PORT:-$(cfg_get AI_PORT)}"
[ -n "$AGENT_PORT_VAL" ] || AGENT_PORT_VAL="8787"
case "$AGENT_PORT_VAL" in ''|*[!0-9]*) err "AI port must be a number: $AGENT_PORT_VAL"; exit 1 ;; esac

JAVA_PORT_VAL="$(cfg_get PORT)"
[ -n "$JAVA_PORT_VAL" ] || JAVA_PORT_VAL="8080"
AGENT_JAVA_URL_VAL="${AGENT_JAVA_URL:-http://127.0.0.1:$JAVA_PORT_VAL}"
DEEPSEEK_MODEL_VAL="$(cfg_get DEEPSEEK_MODEL)"
[ -n "$DEEPSEEK_MODEL_VAL" ] || DEEPSEEK_MODEL_VAL="deepseek-flash"
DEEPSEEK_BASE_URL_VAL="$(cfg_get DEEPSEEK_BASE_URL)"

fetch_health() {
  if command -v curl >/dev/null 2>&1; then
    curl -fsS --max-time 2 "http://127.0.0.1:$AGENT_PORT_VAL/health" 2>/dev/null || return 1
  else
    "$NODE" -e 'fetch(process.argv[1]).then(r=>{if(!r.ok)process.exit(1);return r.text()}).then(t=>console.log(t)).catch(()=>process.exit(1))' "http://127.0.0.1:$AGENT_PORT_VAL/health" 2>/dev/null || return 1
  fi
}

# Reuse a healthy instance on the configured port (fixes the hard-coded 8787 check).
HEALTH_BODY="$(fetch_health || true)"
case "$HEALTH_BODY" in
  *'"ok":true'*)
    info "AI service is already running on http://127.0.0.1:$AGENT_PORT_VAL."
    exit 0
    ;;
esac

mkdir -p "$RUNTIME" || { err "Cannot create runtime directory: $RUNTIME"; exit 1; }
export DEEPSEEK_API_KEY="$DEEPSEEK_API_KEY_VAL"
export AGENT_INTERNAL_TOKEN="$AGENT_INTERNAL_TOKEN_VAL"
export DEEPSEEK_MODEL="$DEEPSEEK_MODEL_VAL"
export AGENT_PORT="$AGENT_PORT_VAL"
export AGENT_JAVA_URL="$AGENT_JAVA_URL_VAL"
if [ -n "$DEEPSEEK_BASE_URL_VAL" ]; then export DEEPSEEK_BASE_URL="$DEEPSEEK_BASE_URL_VAL"; fi
unset DEEPSEEK_API_KEY_VAL AGENT_INTERNAL_TOKEN_VAL DEEPSEEK_MODEL_VAL DEEPSEEK_BASE_URL_VAL JAVA_PORT_VAL AGENT_JAVA_URL_VAL AGENT_PORT_VAL

cd "$AI_DIR" || exit 1
if command -v nohup >/dev/null 2>&1; then
  nohup "$NODE" src/server.mjs > "$RUNTIME/ai.out.log" 2> "$RUNTIME/ai.err.log" &
else
  "$NODE" src/server.mjs > "$RUNTIME/ai.out.log" 2> "$RUNTIME/ai.err.log" &
fi
AI_PID=$!
printf '%s\n' "$AI_PID" > "$PID_FILE.$$" && mv -f "$PID_FILE.$$" "$PID_FILE"
printf 'unix\n' > "$RUNTIME/ai.launcher"

READY=0
attempt=0
while [ "$attempt" -lt 80 ]; do
  if ! kill -0 "$AI_PID" 2>/dev/null; then
    break
  fi
  HEALTH_BODY="$(fetch_health || true)"
  case "$HEALTH_BODY" in
    *'"ok":true'*) READY=1; break ;;
  esac
  sleep 0.25
  attempt=$((attempt + 1))
done

if [ "$READY" != 1 ]; then
  err "AI service failed to start. See $RUNTIME/ai.err.log"
  if [ -s "$RUNTIME/ai.err.log" ]; then
    tail -n 10 "$RUNTIME/ai.err.log" >&2
  fi
  kill -0 "$AI_PID" 2>/dev/null && kill "$AI_PID" 2>/dev/null || true
  rm -f "$PID_FILE" "$RUNTIME/ai.launcher"
  exit 1
fi
info "AI service is ready on http://127.0.0.1:$AGENT_PORT_VAL."
exit 0
