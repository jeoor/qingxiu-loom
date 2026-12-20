#!/usr/bin/env bash
# Stop a local Qingxiu instance started by ./start.sh (Unix / macOS / Linux / Git Bash).
# Only processes whose identity matches the recorded state are stopped. Instances started
# by start.ps1 (launcher != "unix") or AI processes not started by ai-service/start.sh are
# left untouched; use the matching Windows stop script for those.
#
# Usage: ./stop.sh [--help]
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
AI_LAUNCHER="$RUNTIME/ai.launcher"
LOG_DIR_DISPLAY="$RUNTIME"

err() { printf '[ERROR] %s\n' "$*" >&2; }
info() { printf '%s\n' "$*"; }
warn() { printf '[WARN] %s\n' "$*" >&2; }

if [ "${1:-}" = "--help" ] || [ "${1:-}" = "-h" ]; then
  cat <<'USAGE'
Usage: ./stop.sh

Stops the Qingxiu instance started by ./start.sh and (if it was started by
ai-service/start.sh) the AI service. Refuses to stop processes whose recorded
identity does not match, and never stops instances managed by start.ps1.
USAGE
  exit 0
fi
if [ "$#" -gt 0 ]; then err "unexpected argument: $1 (try --help)"; exit 2; fi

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

ERRORS=0
STOPPED_ANY=0

# --- AI service (only if started by the Unix launcher) ---
if [ -f "$AI_PID_FILE" ]; then
  ai_pid="$(tr -d ' \r\n' < "$AI_PID_FILE" 2>/dev/null || true)"
  ai_launcher=""
  [ -f "$AI_LAUNCHER" ] && ai_launcher="$(tr -d ' \r\n' < "$AI_LAUNCHER" 2>/dev/null || true)"
  if [ "$ai_launcher" != "unix" ]; then
    info "AI pid file $AI_PID_FILE was not created by the Unix launcher; leaving the AI service untouched (use .\\ai-service\\stop.ps1 on Windows)."
  elif [ -z "$ai_pid" ] || ! case "$ai_pid" in *[!0-9]*) false;; *) true;; esac; then
    warn "Invalid AI pid file $AI_PID_FILE; removing it."
    rm -f "$AI_PID_FILE" "$AI_LAUNCHER"
  elif ! pid_alive "$ai_pid"; then
    info "The recorded AI process has already exited."
    rm -f "$AI_PID_FILE" "$AI_LAUNCHER"
  else
    cmd="$(proc_command "$ai_pid")"
    if printf '%s' "$cmd" | grep -q 'src/server.mjs'; then
      kill "$ai_pid" 2>/dev/null || true
      i=0
      while [ "$i" -lt 16 ] && pid_alive "$ai_pid"; do sleep 0.25; i=$((i + 1)); done
      if pid_alive "$ai_pid"; then kill -9 "$ai_pid" 2>/dev/null || true; sleep 0.5; fi
      if pid_alive "$ai_pid"; then
        err "Could not stop AI service (PID $ai_pid)."
        ERRORS=$((ERRORS + 1))
      else
        info "Stopped the AI service (PID $ai_pid)."
        STOPPED_ANY=1
        rm -f "$AI_PID_FILE" "$AI_LAUNCHER"
      fi
    else
      err "AI PID $ai_pid does not look like this project's node server; not stopping it."
      ERRORS=$((ERRORS + 1))
    fi
  fi
fi

# --- application ---
if [ ! -f "$STATE" ]; then
  if [ "$STOPPED_ANY" = 0 ]; then info "Qingxiu is not running under this launcher."; fi
  if [ "$ERRORS" -gt 0 ]; then exit 1; fi
  exit 0
fi

pid="$(state_field "$STATE" pid)"
instance_id="$(state_field "$STATE" instanceId)"
port="$(state_field "$STATE" port)"
launcher="$(state_field "$STATE" launcher)"

if [ "$launcher" != "unix" ]; then
  err "State file $STATE was not created by ./start.sh (launcher='${launcher:-none}'). Use the matching stop script (for example .\\stop.ps1). No process was stopped."
  exit 1
fi
if [ -z "$pid" ] || [ -z "$instance_id" ] || ! case "$pid" in *[!0-9]*) false;; *) true;; esac; then
  err "Invalid application state in $STATE. No process was stopped."
  exit 1
fi

if ! pid_alive "$pid"; then
  info "The recorded Qingxiu process has already exited."
  rm -f "$STATE"
  if [ "$ERRORS" -gt 0 ]; then exit 1; fi
  exit 0
fi

cmd="$(proc_command "$pid")"
if [ -z "$cmd" ] || ! printf '%s' "$cmd" | grep -q 'cn.qingxiu.Bootstrap' || ! printf '%s' "$cmd" | grep -q -- "-Dqingxiu.instance=$instance_id"; then
  err "Process identity does not match this project (PID $pid). No process was stopped."
  exit 1
fi

kill "$pid" 2>/dev/null || true
i=0
while [ "$i" -lt 40 ] && pid_alive "$pid"; do
  sleep 0.25
  i=$((i + 1))
done
if pid_alive "$pid"; then
  warn "Qingxiu did not exit after SIGTERM; sending SIGKILL."
  kill -9 "$pid" 2>/dev/null || true
  sleep 1
fi
if pid_alive "$pid"; then
  err "Could not stop Qingxiu (PID $pid). See $LOG_DIR_DISPLAY/app.err.log"
  exit 1
fi
rm -f "$STATE"
info "Stopped Qingxiu instance on port ${port:-?} (PID $pid)."
if [ "$ERRORS" -gt 0 ]; then exit 1; fi
exit 0
