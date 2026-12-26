#!/usr/bin/env bash
# Qingxiu DNA local launcher for the packaged runtime (Linux / macOS / Git Bash).
# Runs the prebuilt WAR through the embedded Tomcat jars shipped in runtime/lib;
# no Maven, Python, external Tomcat or source compilation is required.
#
# Requires: bash, JDK 17+ (java/jar), curl or wget. Node >= 22.19 is needed only
# when the optional AI service is enabled and ai-service/node_modules is installed.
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
NO_BROWSER=0
FOREGROUND=0
NO_AI=0

usage() {
  cat <<'USAGE'
Usage: ./start.sh [options]

  --port N        Embedded Tomcat port (default: PORT env / config/local.properties / 8080).
  --heap-mb N     JVM max heap in MB (default: 512).
  --no-browser    Do not try to open the browser.
  --foreground    Run Tomcat in the foreground (Ctrl+C stops it; no state file is written).
  --no-ai         Do not try to start the optional Node AI service.
  -h, --help      Show this help.

Logs: .runtime/app.out.log and .runtime/app.err.log
State: .runtime/app.json (stop with ./stop.sh; status with ./status.sh)
USAGE
}

err() { printf '[ERROR] %s\n' "$*" >&2; }
info() { printf '%s\n' "$*"; }
warn() { printf '[WARN] %s\n' "$*" >&2; }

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
    --no-browser) NO_BROWSER=1; shift ;;
    --foreground) FOREGROUND=1; shift ;;
    --no-ai) NO_AI=1; shift ;;
    -h|--help) usage; exit 0 ;;
    *) err "unknown argument: $1 (try --help)"; exit 2 ;;
  esac
done

[ -n "$PORT" ] || PORT="$(cfg_get PORT)"
[ -n "$PORT" ] || PORT=8080
case "$PORT" in ''|*[!0-9]*) err "--port must be a number: $PORT"; exit 2 ;; esac
if [ "$PORT" -lt 1024 ] || [ "$PORT" -gt 65535 ]; then err "--port must be between 1024 and 65535: $PORT"; exit 2; fi
case "$HEAP_MB" in ''|*[!0-9]*) err "--heap-mb must be a number: $HEAP_MB"; exit 2 ;; esac

WAR="$ROOT/app/qingxiu.war"
RUNTIME_LIB="$ROOT/runtime/lib"
[ -f "$WAR" ] || { err "Packaged WAR not found: $WAR"; exit 1; }
[ -d "$RUNTIME_LIB" ] || { err "Runtime libraries not found: $RUNTIME_LIB"; exit 1; }

JAVA="$(command -v java 2>/dev/null || true)"
JAR="$(command -v jar 2>/dev/null || true)"
[ -n "$JAVA" ] || { err "Missing dependency: java (install JDK 17+)."; exit 1; }
[ -n "$JAR" ] || { err "Missing dependency: jar (install a full JDK 17+)."; exit 1; }

JAVA_VERSION="$("$JAVA" -version 2>&1 | awk -F'"' '/version/ {print $2; exit}')"
JAVA_MAJOR="${JAVA_VERSION%%.*}"
case "$JAVA_MAJOR" in ''|*[!0-9]*) err "Could not determine the Java version: $JAVA_VERSION"; exit 1 ;; esac
if [ "$JAVA_MAJOR" -lt 17 ]; then err "Java 17+ is required for the packaged runtime (found $JAVA_VERSION)."; exit 1; fi

case "$(uname -s 2>/dev/null || echo unknown)" in
  MINGW*|MSYS*|CYGWIN*) CP_SEP=";" ;;
  *) CP_SEP=":" ;;
esac

pid_alive() { [ -n "${1:-}" ] && kill -0 "$1" 2>/dev/null; }

proc_command() {
  local out=""
  out="$(ps -p "$1" -o command= 2>/dev/null | tr -d '\r' || true)"
  if [ -z "$out" ]; then
    out="$(ps -ef 2>/dev/null | awk -v p="$1" '$2 == p { print; exit }' | tr -d '\r' || true)"
  fi
  printf '%s' "$out"
}

state_field() {
  sed -n "s/.*\"$2\"[[:space:]]*:[[:space:]]*\"\{0,1\}\([^\",}]*\)\"\{0,1\}.*/\1/p" "$1" 2>/dev/null | head -n 1
}

port_in_use() {
  (exec 3<>"/dev/tcp/127.0.0.1/$1") >/dev/null 2>&1 || return 1
  exec 3>&- 3<&-
  return 0
}

ensure_mysql() {
  local db_url port service i
  db_url="$(cfg_get DB_URL)"
  if [ -z "$db_url" ]; then
    warn "DB_URL is empty: running in DEMO mode. Account and database features are unavailable; copy config/local.properties.example to config/local.properties and configure MySQL."
    return
  fi
  case "$db_url" in
    jdbc:mysql://127.0.0.1*|jdbc:mysql://localhost*) ;;
    *) return ;;
  esac
  port="$(printf '%s' "$db_url" | sed -n 's#.*:\([0-9][0-9]*\)/.*#\1#p')"
  [ -n "$port" ] || port=3306
  if port_in_use "$port"; then return; fi
  if command -v systemctl >/dev/null 2>&1; then
    for service in mysql mysqld mariadb; do
      if systemctl list-unit-files --type=service --no-legend 2>/dev/null | grep -q "^${service}\.service"; then
        systemctl start "$service" 2>/dev/null || sudo -n systemctl start "$service" 2>/dev/null || true
        i=0
        while [ "$i" -lt 60 ]; do
          port_in_use "$port" && return
          sleep 0.5
          i=$((i + 1))
        done
      fi
    done
  fi
  warn "MySQL is not listening on 127.0.0.1:$port; account features may be unavailable."
}

fetch_url() {
  if command -v curl >/dev/null 2>&1; then
    curl -fsS --max-time 2 "$1" 2>/dev/null
  elif command -v wget >/dev/null 2>&1; then
    wget -q -O - --timeout=2 "$1" 2>/dev/null
  else
    return 1
  fi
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

# --- reuse an existing packaged instance ---
if [ "$FOREGROUND" = 0 ] && [ -f "$STATE" ]; then
  existing_pid="$(state_field "$STATE" pid)"
  existing_instance="$(state_field "$STATE" instanceId)"
  existing_url="$(state_field "$STATE" url)"
  existing_port="$(state_field "$STATE" port)"
  if pid_alive "${existing_pid:-}"; then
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

if port_in_use "$PORT"; then
  err "Port $PORT is already in use. Try ./start.sh --port 18080 or close the program using it."
  exit 1
fi

ensure_mysql

# --- extract the WAR once per content hash ---
APP_DIR="$ROOT/runtime/app"
MARKER="$APP_DIR/.war.sha256"
if command -v sha256sum >/dev/null 2>&1; then
  WAR_HASH="$(sha256sum "$WAR" | awk '{print $1}')"
elif command -v shasum >/dev/null 2>&1; then
  WAR_HASH="$(shasum -a 256 "$WAR" | awk '{print $1}')"
else
  WAR_HASH="$(stat -c %Y "$WAR" 2>/dev/null || date -r "$WAR" +%s 2>/dev/null || echo unknown)"
fi

NEED_EXTRACT=1
if [ -f "$MARKER" ] && [ -f "$APP_DIR/WEB-INF/web.xml" ] && [ "$(cat "$MARKER" 2>/dev/null)" = "$WAR_HASH" ]; then
  NEED_EXTRACT=0
fi
if [ "$NEED_EXTRACT" = 1 ]; then
  info "Extracting app/qingxiu.war for the local runtime ..."
  rm -rf "$APP_DIR"
  mkdir -p "$APP_DIR" || { err "Cannot create $APP_DIR"; exit 1; }
  if ! ( cd "$APP_DIR" && "$JAR" xf "$WAR" ); then
    err "Failed to extract $WAR"
    exit 1
  fi
  printf '%s' "$WAR_HASH" > "$MARKER" || { err "Cannot write extraction marker"; exit 1; }
fi

CLASSPATH="runtime/app/WEB-INF/classes${CP_SEP}runtime/app/WEB-INF/lib/*${CP_SEP}runtime/lib/*"
WEBAPP_PATH="$APP_DIR"
case "$(uname -s 2>/dev/null || echo unknown)" in
  MINGW*|MSYS*|CYGWIN*)
    if command -v cygpath >/dev/null 2>&1; then WEBAPP_PATH="$(cygpath -w "$APP_DIR")"; fi
    ;;
esac
export QINGXIU_WEBAPP="$WEBAPP_PATH"
export PORT

NATIVE_FLAG=""
if "$JAVA" --enable-native-access=ALL-UNNAMED -version >/dev/null 2>&1; then
  NATIVE_FLAG="--enable-native-access=ALL-UNNAMED"
fi
JAVA_ARGS=(-Xms128m "-Xmx${HEAP_MB}m")
[ -n "$NATIVE_FLAG" ] && JAVA_ARGS+=("$NATIVE_FLAG")

if [ "$FOREGROUND" = 1 ]; then
  info "Starting Qingxiu in the foreground on http://localhost:$PORT/ (Ctrl+C to stop) ..."
  cd "$ROOT" || exit 1
  exec "$JAVA" "${JAVA_ARGS[@]}" -cp "$CLASSPATH" cn.qingxiu.Bootstrap
fi

# --- background start ---
mkdir -p "$RUNTIME" || { err "Cannot create runtime directory: $RUNTIME"; exit 1; }
if [ -r /proc/sys/kernel/random/uuid ]; then
  INSTANCE_ID="$(cat /proc/sys/kernel/random/uuid)"
else
  INSTANCE_ID="$(date +%s)-$$"
fi
URL="http://localhost:$PORT/"
info "Starting Qingxiu on $URL ..."
cd "$ROOT" || exit 1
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
  "$APP_PID" "$INSTANCE_ID" "$PORT" "$URL" "$(date -u +%Y-%m-%dT%H:%M:%SZ)" > "$STATE_TMP" || {
    err "Cannot write state file"; kill "$APP_PID" 2>/dev/null || true; exit 1;
  }
mv -f "$STATE_TMP" "$STATE" || { err "Cannot move state file into place"; kill "$APP_PID" 2>/dev/null || true; exit 1; }

READY=0
attempt=0
while [ "$attempt" -lt 80 ]; do
  if ! pid_alive "$APP_PID"; then break; fi
  body="$(fetch_url "http://127.0.0.1:$PORT/api/health" || true)"
  if [ -n "$body" ] && printf '%s' "$body" | grep -q "$INSTANCE_ID"; then
    READY=1
    break
  fi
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

# --- optional AI service (enabled by config/local.properties and installed node_modules) ---
if [ "$NO_AI" = 0 ]; then
  AI_START="$ROOT/ai-service/start.sh"
  enabled="$(cfg_get AGENT_ENABLED)"
  key="$(cfg_get DEEPSEEK_API_KEY)"
  token="$(cfg_get AGENT_INTERNAL_TOKEN)"
  if [ "$enabled" = "true" ]; then
    if [ -z "$key" ] || [ -z "$token" ]; then
      warn "AGENT_ENABLED=true but DEEPSEEK_API_KEY or AGENT_INTERNAL_TOKEN is empty."
    elif [ ! -d "$ROOT/ai-service/node_modules" ]; then
      warn "AI is enabled but ai-service/node_modules is missing. Run: cd ai-service && npm ci"
    elif [ -f "$AI_START" ]; then
      if ! QINGXIU_RUNTIME_DIR="$RUNTIME" bash "$AI_START"; then
        warn "AI service did not start; the site still works without AI. See $RUNTIME/ai.err.log"
      fi
    fi
  fi
fi

info "Stop this project with ./stop.sh (status: ./status.sh)."
open_browser "$URL"
exit 0
