#!/usr/bin/env bash
# Qingxiu DNA local launcher for Unix / macOS / Linux (and Git Bash on Windows).
# Mirrors start.ps1: compiles with scripts/bootstrap.py, starts the embedded Tomcat,
# polls /api/health and optionally starts the AI service. State lives in .runtime/.
#
# Usage: ./start.sh [--port 8095] [--heap-mb 512] [--compile-only] [--skip-build]
#                   [--no-browser] [--foreground] [--help]
#
# Environment: QINGXIU_RUNTIME_DIR overrides the .runtime state/log directory (used by tests).
# Requires: bash 3.2+, JDK 17+ (java/javac), Python 3. Node >= 22.19 only for the AI service.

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

PORT=""
HEAP_MB=512
COMPILE_ONLY=0
NO_BROWSER=0
FOREGROUND=0
SKIP_BUILD=0

usage() {
  cat <<'USAGE'
Usage: ./start.sh [options]

  --port N        Embedded Tomcat port (default: PORT env / config/local.properties / 8080).
  --heap-mb N     JVM max heap in MB (default: 512).
  --compile-only  Only download dependencies and compile Java; do not start Tomcat.
  --skip-build    Skip scripts/bootstrap.py and start from existing target/classes.
  --no-browser    Do not try to open the browser.
  --foreground    Run Tomcat in the foreground (Ctrl+C stops it; no state file is written).
  -h, --help      Show this help.

Logs: .runtime/app.out.log and .runtime/app.err.log
State: .runtime/app.json (stop with ./stop.sh; status with ./status.sh)
USAGE
}

err() { printf '[ERROR] %s\n' "$*" >&2; }
info() { printf '%s\n' "$*"; }

cfg_get() {
  local key="$1" envval
  envval="$(printenv "$key" 2>/dev/null || true)"
  if [ -n "$envval" ]; then printf '%s' "$envval"; return; fi
  if [ -f "$CONFIG" ]; then
    sed -n "s/^[[:space:]]*${key}[[:space:]]*=[[:space:]]*//p" "$CONFIG" | tail -n 1 | sed -e 's/[[:space:]]*$//' -e 's/^"//' -e 's/"$//'
  fi
}

while [ "$#" -gt 0 ]; do
  case "$1" in
    --port) [ "$#" -ge 2 ] || { err "--port requires a value"; exit 2; }; PORT="$2"; shift 2 ;;
    --port=*) PORT="${1#*=}"; shift ;;
    --heap-mb) [ "$#" -ge 2 ] || { err "--heap-mb requires a value"; exit 2; }; HEAP_MB="$2"; shift 2 ;;
    --heap-mb=*) HEAP_MB="${1#*=}"; shift ;;
    --compile-only) COMPILE_ONLY=1; shift ;;
    --skip-build) SKIP_BUILD=1; shift ;;
    --no-browser) NO_BROWSER=1; shift ;;
    --foreground) FOREGROUND=1; shift ;;
    -h|--help) usage; exit 0 ;;
    *) err "unknown argument: $1 (try --help)"; exit 2 ;;
  esac
done

[ -n "$PORT" ] || PORT="$(cfg_get PORT)"
[ -n "$PORT" ] || PORT=8080
case "$PORT" in ''|*[!0-9]*) err "--port must be a number: $PORT"; exit 2 ;; esac
if [ "$PORT" -lt 1024 ] || [ "$PORT" -gt 65535 ]; then err "--port must be between 1024 and 65535: $PORT"; exit 2; fi
case "$HEAP_MB" in ''|*[!0-9]*) err "--heap-mb must be a number: $HEAP_MB"; exit 2 ;; esac

# --- picking python/java helpers ---
PY=""
for candidate in python3 python; do
  if command -v "$candidate" >/dev/null 2>&1; then PY="$candidate"; break; fi
done
JAVA="$(command -v java 2>/dev/null || true)"
JAVAC="$(command -v javac 2>/dev/null || true)"
[ -n "$PY" ] || { err "Missing dependency: Python 3 (needed for scripts/bootstrap.py)."; exit 1; }
[ -n "$JAVA" ] || { err "Missing dependency: java (install JDK 17+)."; exit 1; }
[ -n "$JAVAC" ] || { err "Missing dependency: javac (install a full JDK 17+)."; exit 1; }
case "$(uname -s 2>/dev/null || echo unknown)" in
  MINGW*|MSYS*|CYGWIN*) CP_SEP=";" ;;
  *) CP_SEP=":" ;;
esac
CLASSPATH="target/classes${CP_SEP}.tools/lib/*"

# --- helpers ---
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

state_field() { # $1 state file, $2 key (simple string/int field in our own JSON)
  sed -n "s/.*\"$2\"[[:space:]]*:[[:space:]]*\"\{0,1\}\([^\",}]*\)\"\{0,1\}.*/\1/p" "$1" 2>/dev/null | head -n 1
}

fetch_url() {
  if command -v curl >/dev/null 2>&1; then
    curl -fsS --max-time 2 "$1" 2>/dev/null || return 1
  else
    "$PY" -c 'import sys,urllib.request; print(urllib.request.urlopen(sys.argv[1], timeout=2).read().decode("utf-8","replace"))' "$1" 2>/dev/null || return 1
  fi
}

port_in_use() {
  "$PY" - "$1" <<'PY'
import socket, sys
port = int(sys.argv[1])
s = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
s.settimeout(0.4)
try:
    s.connect(("127.0.0.1", port))
    print("in-use")
    sys.exit(0)
except OSError:
    pass
finally:
    s.close()
b = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
b.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
try:
    b.bind(("127.0.0.1", port))
except OSError:
    print("in-use")
    sys.exit(0)
finally:
    b.close()
print("free")
PY
}

open_browser() {
  [ "$NO_BROWSER" = 1 ] && return 0
  case "$(uname -s 2>/dev/null || echo unknown)" in
    Darwin) command -v open >/dev/null 2>&1 && open "$1" >/dev/null 2>&1 || true ;;
    MINGW*|MSYS*|CYGWIN*) cmd.exe /c start "" "$1" >/dev/null 2>&1 || true ;;
    *)
      if [ -n "${DISPLAY:-}" ] || [ -n "${WAYLAND_DISPLAY:-}" ]; then
        command -v xdg-open >/dev/null 2>&1 && xdg-open "$1" >/dev/null 2>&1 || true
      fi
      ;;
  esac
}

# --- reuse an existing project instance (state file written by this or another launcher) ---
if [ "$COMPILE_ONLY" = 0 ] && [ -f "$STATE" ]; then
  existing_pid="$(state_field "$STATE" pid)"
  existing_instance="$(state_field "$STATE" instanceId)"
  existing_url="$(state_field "$STATE" url)"
  existing_port="$(state_field "$STATE" port)"
  if pid_alive "$existing_pid"; then
    cmd="$(proc_command "$existing_pid")"
    if [ -n "$existing_instance" ] && printf '%s' "$cmd" | grep -q -- "-Dqingxiu.instance=$existing_instance"; then
      info "Qingxiu is already running: ${existing_url:-http://localhost:$existing_port/}"
      open_browser "${existing_url:-http://localhost:$existing_port/}"
      exit 0
    fi
    info "A different process (PID $existing_pid) is alive; ignoring stale launcher state $STATE."
  fi
  rm -f "$STATE"
fi

# --- compile ---
if [ "$SKIP_BUILD" = 0 ]; then
  info "Preparing dependencies and compiling Java (python -S scripts/bootstrap.py) ..."
  if ! ( cd "$ROOT" && "$PY" -S scripts/bootstrap.py ); then
    err "Dependency preparation or Java compilation failed."
    exit 1
  fi
fi
if [ "$COMPILE_ONLY" = 1 ]; then
  exit 0
fi
[ -d "$ROOT/target/classes" ] || { err "target/classes is missing; run ./start.sh without --skip-build first."; exit 1; }

# --- port check ---
if [ "$(port_in_use "$PORT")" = "in-use" ]; then
  err "Port $PORT is already in use. Try ./start.sh --port 18080 or close the program using it."
  exit 1
fi

# --- java options ---
NATIVE_FLAG=""
if "$JAVA" --enable-native-access=ALL-UNNAMED -version >/dev/null 2>&1; then
  NATIVE_FLAG="--enable-native-access=ALL-UNNAMED"
fi
JAVA_ARGS=(-Xms128m "-Xmx${HEAP_MB}m")
[ -n "$NATIVE_FLAG" ] && JAVA_ARGS+=("$NATIVE_FLAG")

if [ "$FOREGROUND" = 1 ]; then
  info "Starting Qingxiu in the foreground on http://localhost:$PORT/ (Ctrl+C to stop) ..."
  cd "$ROOT" || exit 1
  export PORT
  exec "$JAVA" "${JAVA_ARGS[@]}" -cp "$CLASSPATH" cn.qingxiu.Bootstrap
fi

# --- background start ---
mkdir -p "$RUNTIME" || { err "Cannot create runtime directory: $RUNTIME"; exit 1; }
INSTANCE_ID="$("$PY" -c 'import uuid; print(uuid.uuid4())' 2>/dev/null || true)"
[ -n "$INSTANCE_ID" ] || INSTANCE_ID="$(date +%s)-$$"
URL="http://localhost:$PORT/"
info "Starting Qingxiu on $URL ..."
cd "$ROOT" || exit 1
export PORT
if command -v nohup >/dev/null 2>&1; then
  nohup "$JAVA" "${JAVA_ARGS[@]}" "-Dqingxiu.instance=$INSTANCE_ID" -cp "$CLASSPATH" cn.qingxiu.Bootstrap \
    > "$RUNTIME/app.out.log" 2> "$RUNTIME/app.err.log" &
else
  "$JAVA" "${JAVA_ARGS[@]}" "-Dqingxiu.instance=$INSTANCE_ID" -cp "$CLASSPATH" cn.qingxiu.Bootstrap \
    > "$RUNTIME/app.out.log" 2> "$RUNTIME/app.err.log" &
fi
APP_PID=$!

STATE_TMP="$RUNTIME/app.json.tmp.$$"
printf '{\n  "pid": %s,\n  "instanceId": "%s",\n  "port": %s,\n  "url": "%s",\n  "startedAt": "%s",\n  "launcher": "unix"\n}\n' \
  "$APP_PID" "$INSTANCE_ID" "$PORT" "$URL" "$(date -u +%Y-%m-%dT%H:%M:%SZ)" > "$STATE_TMP" || { err "Cannot write state file"; kill "$APP_PID" 2>/dev/null || true; exit 1; }
mv -f "$STATE_TMP" "$STATE" || { err "Cannot move state file into place"; kill "$APP_PID" 2>/dev/null || true; exit 1; }

READY=0
attempt=0
while [ "$attempt" -lt 60 ]; do
  if ! pid_alive "$APP_PID"; then
    break
  fi
  body="$(fetch_url "http://127.0.0.1:$PORT/api/health" || true)"
  case "$body" in
    *"\"instanceId\":\"$INSTANCE_ID\""*) READY=1; break ;;
  esac
  sleep 0.25
  attempt=$((attempt + 1))
done

if [ "$READY" != 1 ]; then
  err "Startup failed or timed out. See $RUNTIME/app.err.log"
  if [ -s "$RUNTIME/app.err.log" ]; then
    tail -n 12 "$RUNTIME/app.err.log" >&2
  fi
  if pid_alive "$APP_PID"; then
    kill "$APP_PID" 2>/dev/null || true
    sleep 1
    pid_alive "$APP_PID" && kill -9 "$APP_PID" 2>/dev/null || true
  fi
  rm -f "$STATE"
  exit 1
fi

info "Qingxiu DNA is ready: $URL"

# --- AI service (best effort, same as start.ps1) ---
AI_START="$ROOT/ai-service/start.sh"
if [ -f "$AI_START" ]; then
  if ! QINGXIU_RUNTIME_DIR="$RUNTIME" bash "$AI_START"; then
    printf '[WARN] AI service did not start; the site still works without AI. See %s/ai.err.log\n' "$RUNTIME" >&2
  fi
fi

info "Stop this project with ./stop.sh (status: ./status.sh)."
open_browser "$URL"
exit 0
