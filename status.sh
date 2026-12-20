#!/usr/bin/env bash
# Read-only local status for Qingxiu (Unix / macOS / Linux / Git Bash).
# Mirrors status.ps1: shows the recorded preview process and AI service state.
# Never stops or modifies anything.
#
# Usage: ./status.sh [--help]
# Environment: QINGXIU_RUNTIME_DIR overrides the .runtime state/log directory (used by tests).

set -u
LC_ALL=C

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
CONFIG="$ROOT/config/local.properties"
RUNTIME="${QINGXIU_RUNTIME_DIR:-$ROOT/.runtime}"
case "$RUNTIME" in
  /*|[A-Za-z]:/*|[A-Za-z]:\\*) ;;
  *) RUNTIME="$ROOT/$RUNTIME" ;;
esac
STATE="$RUNTIME/app.json"
AI_PID_FILE="$RUNTIME/ai.pid"

if [ "${1:-}" = "--help" ] || [ "${1:-}" = "-h" ]; then
  cat <<'USAGE'
Usage: ./status.sh

Prints the recorded Qingxiu preview process (from .runtime/app.json), its /api/health
summary, and the AI service state (health and recorded pid). Read-only.
USAGE
  exit 0
fi
if [ "$#" -gt 0 ]; then printf '[ERROR] unexpected argument: %s (try --help)\n' "$1" >&2; exit 2; fi

pid_alive() { [ -n "${1:-}" ] && kill -0 "$1" 2>/dev/null; }
proc_command() {
  local out=""
  out="$(ps -p "$1" -o command= 2>/dev/null | tr -d '\r' || true)"
  if [ -z "$out" ]; then
    # BusyBox / MSYS ps does not support -o; fall back to the ps -ef row (PID is column 2).
    out="$(ps -ef 2>/dev/null | awk -v p="$1" '$2 == p { print; exit }' | tr -d '\r' || true)"
  fi
  printf '%s' "$out"
}

state_field() {
  sed -n "s/.*\"$2\"[[:space:]]*:[[:space:]]*\"\{0,1\}\([^\",}]*\)\"\{0,1\}.*/\1/p" "$1" 2>/dev/null | head -n 1
}

cfg_get() {
  local key="$1" envval
  envval="$(printenv "$key" 2>/dev/null || true)"
  if [ -n "$envval" ]; then printf '%s' "$envval"; return; fi
  if [ -f "$CONFIG" ]; then
    sed -n "s/^[[:space:]]*${key}[[:space:]]*=[[:space:]]*//p" "$CONFIG" | tail -n 1 | sed -e 's/[[:space:]]*$//' -e 's/^"//' -e 's/"$//'
  fi
}

fetch_url() {
  if command -v curl >/dev/null 2>&1; then
    curl -fsS --max-time 2 "$1" 2>/dev/null || return 1
  else
    local py=""
    for c in python3 python; do command -v "$c" >/dev/null 2>&1 && { py="$c"; break; }; done
    [ -n "$py" ] || return 1
    "$py" -c 'import sys,urllib.request; print(urllib.request.urlopen(sys.argv[1], timeout=2).read().decode("utf-8","replace"))' "$1" 2>/dev/null || return 1
  fi
}

json_value() {
  sed -n "s/.*\"$2\"[[:space:]]*:[[:space:]]*\"\{0,1\}\([^\",}]*\)\"\{0,1\}.*/\1/p" <<< "$1" | head -n 1
}

# --- application ---
if [ ! -f "$STATE" ]; then
  printf 'Preview: stopped or not managed. Start: ./start.sh --no-browser (or .\\start.ps1 -NoBrowser on Windows)\n'
else
  pid="$(state_field "$STATE" pid)"
  port="$(state_field "$STATE" port)"
  url="$(state_field "$STATE" url)"
  instance_id="$(state_field "$STATE" instanceId)"
  launcher="$(state_field "$STATE" launcher)"
  if pid_alive "$pid"; then
    cmd="$(proc_command "$pid")"
    identity="ok"
    if [ -n "$cmd" ] && [ -n "$instance_id" ] && ! printf '%s' "$cmd" | grep -q -- "-Dqingxiu.instance=$instance_id"; then
      identity="mismatch"
    fi
    if [ "$identity" = "ok" ]; then
      printf 'Preview: running at %s (PID %s, port %s%s)\n' "${url:-http://localhost:$port/}" "$pid" "${port:-?}" "$( [ -n "$launcher" ] && printf ', launcher %s' "$launcher" )"
    else
      printf 'Preview: PID %s is alive but does not match the recorded instance; state may be stale.\n' "$pid"
    fi
    body="$(fetch_url "http://127.0.0.1:$port/api/health" || true)"
    if [ -n "$body" ]; then
      storage="$(json_value "$body" storage)"
      agent="$(json_value "$body" agentEnabled)"
      auth="$(json_value "$body" authenticated)"
      printf 'Health:  /api/health ok (storage=%s, agentEnabled=%s, authenticated=%s)\n' "${storage:-?}" "${agent:-?}" "${auth:-?}"
    else
      printf 'Health:  /api/health not reachable on 127.0.0.1:%s\n' "${port:-?}"
    fi
  else
    printf 'Preview: recorded process (PID %s) is no longer running. Use ./start.sh or .\\start.ps1.\n' "${pid:-?}"
  fi
fi

# --- AI service ---
ai_port="$(cfg_get AI_PORT)"
[ -n "$ai_port" ] || ai_port="8787"
ai_url="http://127.0.0.1:$ai_port/health"
ai_body="$(fetch_url "$ai_url" || true)"
ai_pid=""
if [ -f "$AI_PID_FILE" ]; then ai_pid="$(tr -d ' \r\n' < "$AI_PID_FILE" 2>/dev/null || true)"; fi
case "$ai_body" in
  *'"ok":true'*)
    printf 'AI:      healthy at http://127.0.0.1:%s/health%s\n' "$ai_port" "$( [ -n "$ai_pid" ] && [ -n "$ai_pid" ] && pid_alive "$ai_pid" && printf ' (PID %s)' "$ai_pid" || true )"
    ;;
  *)
    if [ -n "$ai_pid" ] && pid_alive "$ai_pid"; then
      printf 'AI:      process PID %s is alive but http://127.0.0.1:%s/health is not ready\n' "$ai_pid" "$ai_port"
    else
      printf 'AI:      not reachable on http://127.0.0.1:%s/health (may be disabled or not started)\n' "$ai_port"
    fi
    ;;
esac
printf 'Resume: AGENTS.md -> TASKS.md -> docs/handoff.md\n'
exit 0
