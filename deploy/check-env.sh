#!/usr/bin/env bash
# Qingxiu DNA read-only environment check (Unix / macOS / Linux, also Git Bash on Windows).
# Never installs anything, never touches the network and never prints secret values.
#
# Usage:
#   ./deploy/check-env.sh --local     # local development prerequisites (default)
#   ./deploy/check-env.sh --deploy    # remote-deploy client prerequisites + deploy/deploy.env
#   ./deploy/check-env.sh --strict    # treat warnings as failures (useful for CI)
#
# Exit codes: 0 all required checks pass (warnings allowed unless --strict), 1 a check failed.
# Requires: bash 3.2+.

set -u
LC_ALL=C

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT="$(cd "$SCRIPT_DIR/.." && pwd)"
MODE="local"
STRICT=0

PASS=0
WARN=0
FAIL=0
HINTS=()

usage() {
  cat <<'USAGE'
Usage: deploy/check-env.sh [--local | --deploy] [--strict] [--help]

  --local    Check local development prerequisites (default).
  --deploy   Check remote deployment client prerequisites and deploy/deploy.env keys.
  --strict   Treat WARN results as failures (exit 1).
  -h, --help Show this help.

The check is read-only: it installs nothing, makes no network requests and never echoes
secret values (only whether a key is configured). Exit code 0 = no failures.
USAGE
}

pass() { PASS=$((PASS + 1)); printf '[PASS] %s\n' "$*"; }
warn() { WARN=$((WARN + 1)); printf '[WARN] %s\n' "$*"; }
fail() { FAIL=$((FAIL + 1)); printf '[FAIL] %s\n' "$*"; }
info() { printf '[INFO] %s\n' "$*"; }
hint() { HINTS+=("$*"); }

version_ge() { # $1 actual numeric dotted, $2 required numeric dotted
  local IFS=.
  local -a a b
  read -r -a a <<< "$1"
  read -r -a b <<< "$2"
  local i x y
  for i in 0 1 2 3; do
    x="${a[$i]:-0}"
    y="${b[$i]:-0}"
    case "$x" in ''|*[!0-9]*) x=0 ;; esac
    case "$y" in ''|*[!0-9]*) y=0 ;; esac
    if [ "$x" -gt "$y" ]; then return 0; fi
    if [ "$x" -lt "$y" ]; then return 1; fi
  done
  return 0
}

first_line() { printf '%s' "$1" | head -n 1; }

check_java() {
  local out ver major
  if ! command -v java >/dev/null 2>&1; then
    fail "java not found (need JDK 17+; install Temurin/OpenJDK 17 or newer)"
    hint "Install JDK 17+: apt: openjdk-17-jdk-headless | macOS: brew install --cask temurin@17 | Windows: winget install EclipseAdoptium.Temurin.17.JDK"
    return
  fi
  out="$(java -version 2>&1 | head -n 1)"
  ver="$(printf '%s' "$out" | sed -n 's/.*version "\([0-9][0-9._]*\)".*/\1/p')"
  if [ -z "$ver" ]; then
    warn "java found but version could not be parsed: $out"
    return
  fi
  ver="$(printf '%s' "$ver" | sed 's/_/./g')"
  major="${ver%%.*}"
  if [ "$major" = "1" ]; then major="$(printf '%s' "$ver" | cut -d. -f2)"; fi
  if [ "$major" -ge 17 ] 2>/dev/null; then
    pass "java $ver (>= 17)"
  else
    fail "java $ver is too old; JDK 17+ is required"
    hint "Install JDK 17+ and make it the default JAVA_HOME/PATH"
  fi
}

check_javac() {
  local out ver major
  if ! command -v javac >/dev/null 2>&1; then
    fail "javac not found (need a full JDK 17+, not just a JRE)"
    hint "Install a JDK (not JRE): apt: openjdk-17-jdk-headless | macOS: brew install --cask temurin@17"
    return
  fi
  out="$(javac -version 2>&1 | head -n 1)"
  ver="$(printf '%s' "$out" | sed -n 's/.*javac \([0-9][0-9._]*\).*/\1/p')"
  major="${ver%%.*}"
  if [ -n "$ver" ] && [ "$major" -ge 17 ] 2>/dev/null; then
    pass "javac $ver (>= 17)"
  elif [ -n "$ver" ]; then
    fail "javac $ver is too old; JDK 17+ is required"
    hint "Install JDK 17+; bootstrap.py compiles with javac --release 17"
  else
    warn "javac found but version could not be parsed: $out"
  fi
}

check_python() {
  local cmd out ver
  cmd=""
  for candidate in python3 python; do
    if command -v "$candidate" >/dev/null 2>&1; then cmd="$candidate"; break; fi
  done
  if [ -z "$cmd" ]; then
    fail "Python 3 not found (needed for scripts/bootstrap.py and deploy/build helpers)"
    hint "Install Python 3.8+: apt: python3 | macOS: brew install python3 | Windows: winget install Python.Python.3.12"
    return
  fi
  out="$("$cmd" -c 'import sys; print("%d.%d.%d" % sys.version_info[:3])' 2>/dev/null || true)"
  ver="$out"
  if [ -z "$ver" ]; then
    fail "$cmd found but not a working Python 3 interpreter"
    hint "Ensure 'python3' (or 'python') points to Python 3"
    return
  fi
  if version_ge "$ver" "3.8"; then
    pass "python ($cmd) $ver"
  else
    warn "python ($cmd) $ver is older than 3.8; scripts use only the standard library, but 3.8+ is recommended"
  fi
}

check_node() {
  local out ver required
  required="$(sed -n 's/.*"node"[[:space:]]*:[[:space:]]*">=\([0-9][0-9.]*\)".*/\1/p' "$ROOT/ai-service/package.json" 2>/dev/null | head -n 1)"
  [ -n "$required" ] || required="22.19.0"
  if ! command -v node >/dev/null 2>&1; then
    warn "node not found; the AI service (ai-service/) will not start (required: node >= $required)"
    hint "Install Node.js >= $required (only needed when AGENT_ENABLED=true): https://nodejs.org/ or nvm"
    return
  fi
  out="$(node -v 2>/dev/null | tr -d 'v')"
  if version_ge "$out" "$required"; then
    pass "node v$out (>= $required for ai-service)"
  else
    warn "node v$out is older than $required required by ai-service/package.json; AI service may fail"
    hint "Upgrade Node.js to >= $required"
  fi
}

check_npm() {
  if command -v npm >/dev/null 2>&1; then
    local v
    v="$(npm -v 2>/dev/null || true)"
    pass "npm ${v:-found}"
    if [ ! -d "$ROOT/ai-service/node_modules" ]; then
      warn "ai-service/node_modules is missing; run 'npm ci' in ai-service before enabling AI"
      hint "cd ai-service && npm ci"
    fi
  elif [ -d "$ROOT/ai-service/node_modules" ]; then
    pass "npm not found, but ai-service/node_modules is already installed"
  else
    warn "npm not found and ai-service/node_modules is missing; AI service dependencies are not installed"
    hint "Install Node.js (includes npm), then run: cd ai-service && npm ci"
  fi
}

check_jar() {
  local required="$1"
  if command -v jar >/dev/null 2>&1; then
    pass "jar found ($(jar --version 2>&1 | head -n 1 | tr -d '\r'))"
  elif [ "$required" = "required" ]; then
    fail "jar not found (needed to package the WAR); install a JDK 17+"
    hint "Install a full JDK 17+ (jar ships with the JDK)"
  else
    warn "jar not found; deploy build needs 'jar' to package the WAR (start.sh does not)"
    hint "Install a full JDK 17+; jar is included with the JDK"
  fi
}

check_optional() {
  local name="$1" required="$2" hinttext="$3"
  if command -v "$name" >/dev/null 2>&1; then
    pass "$name found"
  elif [ "$required" = "required" ]; then
    fail "$name not found; $hinttext"
    hint "Install $name: $hinttext"
  elif [ "$required" = "warn" ]; then
    warn "$name not found; $hinttext"
    hint "Install $name: $hinttext"
  else
    info "$name not found (optional)"
  fi
}

check_ssh() {
  local required="$1"
  if command -v ssh >/dev/null 2>&1 && command -v scp >/dev/null 2>&1; then
    pass "ssh and scp found"
  elif [ "$required" = "required" ]; then
    fail "ssh/scp not found (required to upload a remote deployment)"
    hint "Install OpenSSH client (Ubuntu: openssh-client; macOS: built in; Windows: OpenSSH Client feature)"
  else
    warn "ssh/scp not found; remote deployment from this machine is unavailable"
    hint "Install OpenSSH client"
  fi
}

check_bash() {
  local v="${BASH_VERSION%%(*}"
  if version_ge "$v" "3.2"; then
    pass "bash $v (>= 3.2)"
  else
    fail "bash $v is too old; bash 3.2+ is required"
    hint "macOS: brew install bash; Linux: use your distribution's bash"
  fi
}

# Read KEY=VALUE from an env file without printing the value.
env_file_get() {
  local file="$1" key="$2" line value
  [ -f "$file" ] || return 0
  line="$(grep -E "^[[:space:]]*${key}=" "$file" 2>/dev/null | tail -n 1 || true)"
  [ -n "$line" ] || return 0
  value="${line#*=}"
  value="$(printf '%s' "$value" | sed -e 's/^[[:space:]]*//' -e 's/[[:space:]]*$//' -e 's/^"//' -e 's/"$//' -e "s/^'//" -e "s/'$//")"
  printf '%s' "$value"
}

effective_config() { # $1 key -> resolves env first (AppConfig precedence), then config/local.properties
  local key="$1" val
  val="$(printenv "$key" 2>/dev/null || true)"
  if [ -n "$val" ]; then
    printf '%s' "$val"
    return
  fi
  env_file_get "$ROOT/config/local.properties" "$key"
}

check_local_config() {
  local example="$ROOT/config/application.example.properties"
  local local_file="$ROOT/config/local.properties"
  if [ -f "$example" ]; then pass "config/application.example.properties found"; else warn "config/application.example.properties missing"; fi
  if [ -f "$local_file" ]; then
    pass "config/local.properties found (git-ignored; environment variables take precedence)"
  else
    warn "config/local.properties not found; the app can still run in curated DEMO mode (no MySQL, browser-local works)"
    hint "Copy config/application.example.properties to config/local.properties and fill in the values you need."
  fi

  local db_url ds db_user agent_enabled token pi_url chat_key ai_port
  db_url="$(effective_config DB_URL)"
  ds="$(effective_config DEEPSEEK_API_KEY)"
  db_user="$(effective_config DB_USER)"
  agent_enabled="$(effective_config AGENT_ENABLED)"
  token="$(effective_config AGENT_INTERNAL_TOKEN)"
  pi_url="$(effective_config PI_SERVICE_URL)"
  chat_key="$(effective_config CHAT_ENCRYPTION_KEY)"
  ai_port="$(effective_config AI_PORT)"

  if [ -n "$db_url" ]; then
    pass "DB_URL is configured (MySQL mode; DB_USER=${db_user:-<empty>})"
    if [ -z "$(effective_config DB_PASSWORD)" ]; then
      warn "DB_PASSWORD is empty (OK for passwordless local accounts only)"
    else
      pass "DB_PASSWORD is set (value not printed)"
    fi
  else
    info "DB_URL is empty: curated DEMO mode (no MySQL; logged-in works are browser-local). Configure DB_URL for MySQL."
  fi

  if [ -n "$ds" ]; then pass "DEEPSEEK_API_KEY is set (value not printed)"; else warn "DEEPSEEK_API_KEY is not set: AI answers are unavailable"; hint "Set DEEPSEEK_API_KEY in config/local.properties or the environment."; fi
  if [ -n "$pi_url" ]; then pass "PI_SERVICE_URL=$pi_url"; else warn "PI_SERVICE_URL is empty: Java agent endpoints will be disabled"; fi
  if [ -n "$ai_port" ]; then info "AI_PORT=$ai_port (must match PI_SERVICE_URL port)"; fi
  if [ "$(printf '%s' "$agent_enabled" | tr '[:upper:]' '[:lower:]')" = "true" ]; then
    pass "AGENT_ENABLED=true"
    if [ -z "$token" ]; then fail "AGENT_ENABLED=true but AGENT_INTERNAL_TOKEN is empty"; hint "Generate a random 64-hex token (e.g. openssl rand -hex 32) and use the same value for the Java app and ai-service."; else pass "AGENT_INTERNAL_TOKEN is set (value not printed)"; fi
  else
    info "AGENT_ENABLED is not true: /api/agent/* is disabled (normal when AI is not configured yet)"
    if [ -z "$token" ]; then info "AGENT_INTERNAL_TOKEN is not set (required only when enabling AI)"; fi
  fi
  if [ -n "$chat_key" ]; then pass "CHAT_ENCRYPTION_KEY is set (value not printed)"; else warn "CHAT_ENCRYPTION_KEY is not set: logged-in AI conversation persistence is unavailable"; hint "Generate a 32-byte Base64 key (e.g. openssl rand -base64 32) and store it as CHAT_ENCRYPTION_KEY."; fi
}

check_deploy_config() {
  local env_file="${QINGXIU_DEPLOY_ENV:-$ROOT/deploy/deploy.env}"
  if [ ! -f "$env_file" ]; then
    fail "deploy env file not found: $env_file"
    hint "Copy deploy/deploy.env.example to deploy/deploy.env (git-ignored) and fill in DEPLOY_HOST / DEPLOY_USER and the remote paths."
    return
  fi
  pass "deploy env file found: $env_file (values not printed)"
  local missing=() key val
  for key in DEPLOY_HOST DEPLOY_USER; do
    val="$(env_file_get "$env_file" "$key")"
    if [ -z "$val" ]; then missing+=("$key"); fi
  done
  if [ "${#missing[@]}" -gt 0 ]; then
    fail "required deploy.env keys missing: ${missing[*]}"
    hint "Set DEPLOY_HOST and DEPLOY_USER in deploy/deploy.env."
  else
    pass "DEPLOY_HOST and DEPLOY_USER are set"
  fi
  local host user port key_file
  host="$(env_file_get "$env_file" DEPLOY_HOST)"
  user="$(env_file_get "$env_file" DEPLOY_USER)"
  port="$(env_file_get "$env_file" DEPLOY_PORT)"
  info "deploy target: ${user}@${host}:${port:-22} (staging: $(env_file_get "$env_file" DEPLOY_REMOTE_STAGING))"
  key_file="$(env_file_get "$env_file" DEPLOY_SSH_KEY)"
  if [ -n "$key_file" ]; then
    case "$key_file" in
      "~"/*) key_file="$HOME/${key_file#\~/}" ;;
    esac
    if [ -f "$key_file" ]; then
      pass "DEPLOY_SSH_KEY file exists: $key_file"
      if [ -r "$key_file" ]; then pass "DEPLOY_SSH_KEY is readable"; else fail "DEPLOY_SSH_KEY is not readable: $key_file"; fi
    else
      fail "DEPLOY_SSH_KEY file not found: $key_file"
      hint "Set DEPLOY_SSH_KEY to an existing private key path (or leave it empty to use ssh-agent/default keys)."
    fi
  else
    info "DEPLOY_SSH_KEY is empty: ssh will use ssh-agent or default ~/.ssh keys"
  fi
  if [ -n "$(env_file_get "$env_file" QINGXIU_DB_PASSWORD)" ] || [ -n "$(env_file_get "$env_file" QINGXIU_DB_MIGRATE_PASSWORD)" ]; then
    pass "remote DB migration credentials are present in deploy.env (values not printed)"
  else
    info "No DB migration password in deploy.env; use remote-install with a server-side env file or run --skip-db"
  fi
  local nopass
  nopass="$(env_file_get "$env_file" QINGXIU_DB_BASELINE)"
  if [ "$nopass" = "1" ]; then info "QINGXIU_DB_BASELINE=1: remote migrations will baseline without executing existing files. Use only on a current production schema."; fi
  if [ -n "$(env_file_get "$env_file" QINGXIU_SYNC_ASSETS_CMD)" ]; then pass "QINGXIU_SYNC_ASSETS_CMD is configured"; else info "QINGXIU_SYNC_ASSETS_CMD is not configured: static asset sync will be skipped by remote-install"; fi
  if grep -qE '^[[:space:]]*(DEPLOY_SSH_KEY|QINGXIU_DB_PASSWORD|QINGXIU_DB_MIGRATE_PASSWORD)=.*(BEGIN|PRIVATE KEY)' "$env_file" 2>/dev/null; then
    fail "deploy.env appears to contain a private key; reference a key file path instead"
  fi
}

main() {
  while [ "$#" -gt 0 ]; do
    case "$1" in
      --local) MODE="local"; shift ;;
      --deploy) MODE="deploy"; shift ;;
      --strict) STRICT=1; shift ;;
      -h|--help) usage; exit 0 ;;
      *) printf '[FAIL] unknown argument: %s (try --help)\n' "$1" >&2; exit 2 ;;
    esac
  done

  printf '== Qingxiu environment check (mode: %s, strict: %s) ==\n' "$MODE" "$STRICT"
  printf '== OS: %s %s ==\n' "$(uname -s 2>/dev/null || echo unknown)" "$(uname -m 2>/dev/null || echo unknown)"

  check_bash
  check_java
  check_javac
  check_python

  if [ "$MODE" = "local" ]; then
    check_node
    check_npm
    check_jar "optional"
    check_optional mysql "warn" "needed for MySQL mode, SQL migrations and backups (DEMO mode works without it)"
    check_optional mysqldump "warn" "needed for database backups (migrate.sh --backup-dir) and remote snapshots"
    check_optional curl "warn" "used by health checks and manual verification"
    check_optional tar "warn" "used by deploy packaging"
    check_optional gzip "warn" "used by migrate.sh backups and remote DB dumps"
    check_optional git "optional" "optional"
    check_ssh "optional"
    check_local_config
  else
    check_ssh "required"
    check_optional tar "required" "needed to create the deployment package"
    check_optional curl "required" "helps verify deployment endpoints after release"
    check_optional rsync "optional" "optional alternative for manual asset sync (deploy uses scp)"
    check_optional gzip "optional" "optional"
    check_optional git "optional" "optional"
    check_optional gh "optional" "optional (only for open-source publishing; not used by deploy)"
    check_deploy_config
    info "Remote server prerequisites (checked on the server by remote-install): JDK 17+, Node >= 22.19 + npm ci, MySQL client, systemd, curl, tar, gzip."
  fi

  printf '\n== Summary: %d pass, %d warn, %d fail ==\n' "$PASS" "$WARN" "$FAIL"
  if [ "${#HINTS[@]}" -gt 0 ]; then
    printf 'Suggested actions:\n'
    local h
    for h in "${HINTS[@]}"; do printf '  - %s\n' "$h"; done
  fi
  if [ "$FAIL" -gt 0 ]; then
    printf 'Result: FAIL (fix the %d failed check(s) above)\n' "$FAIL"
    exit 1
  fi
  if [ "$STRICT" = 1 ] && [ "$WARN" -gt 0 ]; then
    printf 'Result: FAIL (--strict: %d warning(s) treated as failures)\n' "$WARN"
    exit 1
  fi
  printf 'Result: OK\n'
  exit 0
}

main "$@"
