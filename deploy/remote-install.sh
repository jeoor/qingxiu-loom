#!/usr/bin/env bash
# Qingxiu DNA remote installer (runs on the Linux server as root, normally invoked by
# deploy/deploy.sh or deploy/deploy.ps1 over SSH).
#
# Flow:
#   1. Validate the package and configuration (no changes yet).
#   2. Back up the current WAR, AI server.mjs and MySQL database (mysqldump) into
#      $QINGXIU_BACKUP_DIR/pre-<UTC timestamp>/.
#   3. Optionally apply SQL migrations (database/migrate.sh; skipped with --skip-db).
#   4. Install the WAR (atomic move, unpacked ROOT removed) and AI server.mjs.
#   5. Restart services, wait for health, run the configured static asset sync.
#   6. On any failure after changes begin, restore the backed-up files and restart.
#      Database migrations are NOT rolled back automatically; the dump path is printed.
#
# Configuration comes from defaults + /etc/qingxiu/db-migrate.env (if present) +
# the file passed with --env. No host names, keys or passwords are hard-coded here.
# Use `--dry-run` to preview every action without touching the system.
#
# Usage:
#   sudo bash remote-install.sh --package /tmp/qingxiu-deploy/release.tar.gz \
#        [--env /tmp/qingxiu-deploy/remote.env] [--skip-db] [--skip-ai] [--skip-sync]
#        [--dry-run] [--no-restart] [--allow-non-root] [--help]

set -u
LC_ALL=C

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
WORK=""
BACKUP_PATH=""
DB_EXISTS=0
CHANGES_STARTED=0
SYSTEMD_ACTIVE_CHECK=0

DRY_RUN=0
DB_SEPARATE=0
SKIP_DB=0
SKIP_AI=0
SKIP_SYNC=0
NO_RESTART=0
ALLOW_NON_ROOT=0
PACKAGE=""
ENV_FILE=""
PASSWORD_PROMPTED=0

log()  { printf '%s\n' "$*"; }
step() { printf '\n== %s ==\n' "$*"; }
note() { printf '[NOTE] %s\n' "$*"; }
warn() { printf '[WARN] %s\n' "$*" >&2; }
fail() { printf '[ERROR] %s\n' "$*" >&2; exit 1; }

usage() {
  cat <<'USAGE'
Usage: remote-install.sh --package FILE [options]

  --package FILE       Release tarball built by deploy.sh / deploy.ps1 (required).
  --env FILE           Shell-compatible KEY=VALUE config file (uploaded with the package).
  --skip-db            Do not back up or migrate MySQL (no database changes).
  --skip-ai            Do not install or restart the AI service / server.mjs.
  --skip-sync          Do not run QINGXIU_SYNC_ASSETS_CMD.
  --dry-run            Print the plan; make no changes (allowed as non-root).
  --no-restart         Install files and migrate, but do not restart services or run
                       health checks (rollback on failure is then unavailable).
  --allow-non-root     Testing only: skip the root requirement (requires writable paths).
  -h, --help           Show this help.

Defaults match deploy/systemd templates: /opt/qingxiu, /opt/tomcat, services qingxiu and
qingxiu-ai, health at 127.0.0.1:8080/api/health and 127.0.0.1:8787/health.
USE WITH CARE: this script replaces the production WAR and AI entry point after backing
them up. Always run once with --dry-run first and keep a database backup.
USAGE
}

# ---------------------------------------------------------------- helpers ----
load_env_file() {
  local file="$1"
  [ -n "$file" ] || return 0
  [ -f "$file" ] || fail "env file not found: $file"
  local mode
  mode="$(stat -c '%a' "$file" 2>/dev/null || true)"
  if [ -n "$mode" ]; then
    case "${mode:1:1}" in 2|3|6|7) fail "refusing group-writable env file: $file (chmod 600)";; esac
    case "${mode:2:1}" in 2|3|6|7) fail "refusing world-writable env file: $file (chmod 600)";; esac
  fi
  # shellcheck disable=SC1090
  set -a
  . "$file" || fail "cannot read env file: $file"
  set +a
}

set_defaults() {
  QINGXIU_APP_HOME="${QINGXIU_APP_HOME:-/opt/qingxiu}"
  QINGXIU_APP_USER="${QINGXIU_APP_USER:-qingxiu}"
  QINGXIU_APP_GROUP="${QINGXIU_APP_GROUP:-$QINGXIU_APP_USER}"
  QINGXIU_TOMCAT_HOME="${QINGXIU_TOMCAT_HOME:-/opt/tomcat}"
  QINGXIU_WAR_PATH="${QINGXIU_WAR_PATH:-$QINGXIU_TOMCAT_HOME/webapps/ROOT.war}"
  QINGXIU_WAR_UNPACK_DIR="${QINGXIU_WAR_UNPACK_DIR:-${QINGXIU_WAR_PATH%.war}}"
  QINGXIU_SERVICE="${QINGXIU_SERVICE:-qingxiu}"
  QINGXIU_AI_SERVICE="${QINGXIU_AI_SERVICE-qingxiu-ai}"
  QINGXIU_AI_DIR="${QINGXIU_AI_DIR:-$QINGXIU_APP_HOME/ai-service}"
  QINGXIU_BACKUP_DIR="${QINGXIU_BACKUP_DIR:-$QINGXIU_APP_HOME/backups}"
  QINGXIU_AVATAR_DIR="${QINGXIU_AVATAR_DIR:-$QINGXIU_APP_HOME/avatars}"
  QINGXIU_HEALTH_URL="${QINGXIU_HEALTH_URL:-http://127.0.0.1:8080/api/health}"
  QINGXIU_AI_HEALTH_URL="${QINGXIU_AI_HEALTH_URL:-http://127.0.0.1:8787/health}"
  QINGXIU_SYSTEMCTL="${QINGXIU_SYSTEMCTL:-systemctl}"
  QINGXIU_REQUIRE_MYSQL="${QINGXIU_REQUIRE_MYSQL:-0}"
  QINGXIU_BACKUP_KEEP="${QINGXIU_BACKUP_KEEP:-0}"
  QINGXIU_NPM_CI="${QINGXIU_NPM_CI:-1}"
  QINGXIU_DB_NAME="${QINGXIU_DB_NAME:-qingxiu_dna}"
  QINGXIU_DB_HOST="${QINGXIU_DB_HOST:-127.0.0.1}"
  QINGXIU_DB_PORT="${QINGXIU_DB_PORT:-3306}"
  QINGXIU_DB_CREATE="${QINGXIU_DB_CREATE:-1}"
  QINGXIU_DB_BASELINE="${QINGXIU_DB_BASELINE:-0}"
  # Default: no extra sync command. Static assets are bundled in the WAR and served locally
  # (Tomcat or the operator's own Nginx static directory). Set QINGXIU_SYNC_ASSETS_CMD only if
  # you maintain your own local static directory and have a sync command for it.
  QINGXIU_SYNC_ASSETS_CMD="${QINGXIU_SYNC_ASSETS_CMD-}"
  if [ -z "${MYSQL_PWD+x}" ] && [ -n "${QINGXIU_DB_PASSWORD:-}" ]; then
    export MYSQL_PWD="$QINGXIU_DB_PASSWORD"
  fi
}

cleanup() {
  if [ -n "$WORK" ] && [ -d "$WORK" ]; then
    rm -rf "$WORK"
  fi
  if [ "$PASSWORD_PROMPTED" = 1 ]; then
    unset MYSQL_PWD 2>/dev/null || true
  fi
}

parse_args() {
  while [ "$#" -gt 0 ]; do
    case "$1" in
      --package) [ "$#" -ge 2 ] || fail "--package requires a value"; PACKAGE="$2"; shift 2 ;;
      --package=*) PACKAGE="${1#*=}"; shift ;;
      --env) [ "$#" -ge 2 ] || fail "--env requires a value"; ENV_FILE="$2"; shift 2 ;;
      --env=*) ENV_FILE="${1#*=}"; shift ;;
      --skip-db) SKIP_DB=1; shift ;;
      --skip-ai) SKIP_AI=1; shift ;;
      --skip-sync) SKIP_SYNC=1; shift ;;
      --dry-run) DRY_RUN=1; shift ;;
      --no-restart) NO_RESTART=1; shift ;;
      --allow-non-root) ALLOW_NON_ROOT=1; shift ;;
      -h|--help) usage; exit 0 ;;
      *) fail "unknown argument: $1 (try --help)" ;;
    esac
  done
}

proc_available() { command -v "$1" >/dev/null 2>&1; }

run_cmd() {
  if [ "$DRY_RUN" = 1 ]; then
    printf '[DRY-RUN] %s\n' "$*"
    return 0
  fi
  "$@"
}

as_app() {
  if [ "$(id -u)" = 0 ] && [ -n "${QINGXIU_APP_USER:-}" ]; then
    if command -v runuser >/dev/null 2>&1; then
      runuser -u "$QINGXIU_APP_USER" -- "$@"
    elif command -v sudo >/dev/null 2>&1; then
      sudo -u "$QINGXIU_APP_USER" -- "$@"
    else
      "$@"
    fi
  else
    "$@"
  fi
}

install_file() { # src dest mode
  local src="$1" dest="$2" mode="$3" tmp="${2}.new.$$"
  if [ "$DRY_RUN" = 1 ]; then
    printf '[DRY-RUN] install -o %s -g %s -m %s %s %s\n' "$QINGXIU_APP_USER" "$QINGXIU_APP_GROUP" "$mode" "$src" "$dest"
    return 0
  fi
  mkdir -p "$(dirname "$dest")" || return 1
  if command -v install >/dev/null 2>&1; then
    install -o "$QINGXIU_APP_USER" -g "$QINGXIU_APP_GROUP" -m "$mode" "$src" "$tmp" || return 1
  else
    cp "$src" "$tmp" || return 1
    chmod "$mode" "$tmp" || return 1
    chown "$QINGXIU_APP_USER:$QINGXIU_APP_GROUP" "$tmp" 2>/dev/null || true
  fi
  mv -f "$tmp" "$dest" || return 1
}

install_dir() { # dir mode
  local dir="$1" mode="$2"
  if [ "$DRY_RUN" = 1 ]; then
    printf '[DRY-RUN] install -d -o %s -g %s -m %s %s\n' "$QINGXIU_APP_USER" "$QINGXIU_APP_GROUP" "$mode" "$dir"
    return 0
  fi
  [ -d "$dir" ] && return 0
  mkdir -p "$dir" || return 1
  chown "$QINGXIU_APP_USER:$QINGXIU_APP_GROUP" "$dir" 2>/dev/null || true
  chmod "$mode" "$dir" || true
}

http_get() { # url -> prints body, returns 0 on HTTP 2xx
  curl -fsS --max-time 3 "$1" 2>/dev/null
}

wait_health() { # url label require_mysql timeout_seconds
  local url="$1" label="$2" require_mysql="$3" timeout="${4:-60}" i=0 body
  if [ "$DRY_RUN" = 1 ]; then
    printf '[DRY-RUN] wait for health: %s (%s)\n' "$url" "$label"
    return 0
  fi
  while [ "$i" -lt "$timeout" ]; do
    if body="$(http_get "$url")"; then
      case "$body" in
        *'"storage":"MYSQL_UNAVAILABLE"'*)
          printf '  %s health reports MYSQL_UNAVAILABLE\n' "$label" >&2
          ;;
        *)
          if [ "$require_mysql" = 1 ]; then
            case "$body" in
              *'"storage":"MYSQL"'*)
                log "Health OK: $label ($url)"
                return 0
                ;;
            esac
          else
            log "Health OK: $label ($url)"
            return 0
          fi
          ;;
      esac
    fi
    sleep 1
    i=$((i + 1))
  done
  printf '[ERROR] Health check failed for %s: %s\n' "$label" "$url" >&2
  return 1
}

# ------------------------------------------------------------- validation ----
validate_environment() {
  step "Validating package and configuration"
  [ -n "$PACKAGE" ] || fail "--package is required (try --help)"
  [ -f "$PACKAGE" ] || fail "package not found: $PACKAGE"

  if [ "$(id -u)" != 0 ] && [ "$DRY_RUN" != 1 ] && [ "$ALLOW_NON_ROOT" != 1 ]; then
    fail "remote-install must run as root (use sudo -n, or pass --dry-run to preview)"
  fi
  if [ "$(id -u)" != 0 ] && [ "$DRY_RUN" != 1 ]; then
    warn "running as non-root with --allow-non-root (testing only)"
  fi

  for tool in tar curl; do
    proc_available "$tool" || fail "required command not found: $tool"
  done
  if [ "$SKIP_AI" != 1 ] && [ -n "$QINGXIU_AI_SERVICE" ] && [ "$NO_RESTART" != 1 ]; then
    proc_available "$QINGXIU_SYSTEMCTL" || fail "systemctl not found ($QINGXIU_SYSTEMCTL); install systemd or set QINGXIU_SYSTEMCTL"
  fi
  if [ "$NO_RESTART" != 1 ] && [ -n "$QINGXIU_SERVICE" ]; then
    proc_available "$QINGXIU_SYSTEMCTL" || fail "systemctl not found ($QINGXIU_SYSTEMCTL); install systemd or set QINGXIU_SYSTEMCTL"
  fi

  # Extract into a private temp directory to inspect the package.
  WORK="$(mktemp -d "${TMPDIR:-/tmp}/qingxiu-install.XXXXXX")" || fail "cannot create temp directory"
  tar -xzf "$PACKAGE" -C "$WORK" || fail "cannot extract package: $PACKAGE"
  [ -f "$WORK/app/qingxiu.war" ] || fail "package is missing app/qingxiu.war"
  if [ "$SKIP_DB" != 1 ] && { [ ! -f "$WORK/database/migrate.sh" ] || [ ! -f "$WORK/database/001_schema.sql" ]; }; then
    SKIP_DB=1
    DB_SEPARATE=1
    log "No database/ in this website package; skipping database backup/migration (use the separate database release package)."
  fi
  if [ "$SKIP_DB" != 1 ]; then
    proc_available mysql || fail "mysql client not found (needed for DB migration/backup); install it or pass --skip-db"
    proc_available mysqldump || fail "mysqldump not found (needed for DB backup); install it or pass --skip-db"
    [ -f "$WORK/database/migrate.sh" ] || fail "package is missing database/migrate.sh"
    [ -f "$WORK/database/001_schema.sql" ] || fail "package is missing database/001_schema.sql"
  fi
  if [ "$SKIP_AI" != 1 ]; then
    [ -f "$WORK/ai-service/src/server.mjs" ] || fail "package is missing ai-service/src/server.mjs"
  fi

  if [ "$(id -u)" = 0 ] && ! id "$QINGXIU_APP_USER" >/dev/null 2>&1; then
    fail "system user '$QINGXIU_APP_USER' does not exist (create it or set QINGXIU_APP_USER)"
  fi
  if [ "$DRY_RUN" != 1 ]; then
    [ -d "$QINGXIU_TOMCAT_HOME" ] || fail "TOMCAT_HOME not found: $QINGXIU_TOMCAT_HOME (set QINGXIU_TOMCAT_HOME)"
    [ -d "$(dirname "$QINGXIU_WAR_PATH")" ] || fail "WAR directory not found: $(dirname "$QINGXIU_WAR_PATH")"
    [ -d "$QINGXIU_APP_HOME" ] || fail "APP_HOME not found: $QINGXIU_APP_HOME (create it or set QINGXIU_APP_HOME)"
  fi

  if [ "$SKIP_DB" != 1 ]; then
    [ -n "${QINGXIU_DB_USER:-}" ] || fail "no DB migration credentials: set QINGXIU_DB_USER/QINGXIU_DB_PASSWORD in deploy.env, or put them in /etc/qingxiu/db-migrate.env, or pass --skip-db"
    case "$QINGXIU_DB_NAME" in ''|*[!A-Za-z0-9_]*) fail "invalid QINGXIU_DB_NAME: $QINGXIU_DB_NAME" ;; esac
  fi
  log "Package: $PACKAGE"
  log "Target : WAR=$QINGXIU_WAR_PATH services=${QINGXIU_SERVICE:-<none>}/${QINGXIU_AI_SERVICE:-<disabled>}"
  log "Backups: $QINGXIU_BACKUP_DIR"
  log "Flags  : skip-db=$SKIP_DB skip-ai=$SKIP_AI skip-sync=$SKIP_SYNC dry-run=$DRY_RUN no-restart=$NO_RESTART"
}

# ---------------------------------------------------------------- database ----
db_query() {
  # Runs mysql as the migration account; returns stdout. Password stays in MYSQL_PWD.
  local sql="$1" db="${2:-}"
  if [ -n "$db" ]; then
    mysql -h "$QINGXIU_DB_HOST" -P "$QINGXIU_DB_PORT" -u "$QINGXIU_DB_USER" --batch --skip-column-names --default-character-set=utf8mb4 -e "$sql" "$db"
  else
    mysql -h "$QINGXIU_DB_HOST" -P "$QINGXIU_DB_PORT" -u "$QINGXIU_DB_USER" --batch --skip-column-names --default-character-set=utf8mb4 -e "$sql"
  fi
}

db_dump() { # target_file
  local target="$1" pargs
  pargs=(-h "$QINGXIU_DB_HOST" -P "$QINGXIU_DB_PORT" -u "$QINGXIU_DB_USER" --default-character-set=utf8mb4 --single-transaction --quick --set-gtid-purged=OFF)
  if mysqldump --help 2>/dev/null | grep -q -- '--no-tablespaces'; then
    pargs+=(--no-tablespaces)
  fi
  if command -v gzip >/dev/null 2>&1; then
    target="${target}.gz"
    if ! mysqldump "${pargs[@]}" "$QINGXIU_DB_NAME" 2>"$WORK/dump.err" | gzip -c > "$target"; then
      rm -f "$target"
      return 1
    fi
  else
    if ! mysqldump "${pargs[@]}" "$QINGXIU_DB_NAME" > "$target" 2>"$WORK/dump.err"; then
      rm -f "$target"
      return 1
    fi
  fi
  [ -s "$target" ] || { rm -f "$target"; return 1; }
  printf '%s' "$target"
}

migrate_db() {
  local exists="$1" mpargs=()
  [ "$DRY_RUN" = 1 ] && { printf '[DRY-RUN] database migrate (exists=%s create=%s baseline=%s)\n' "$exists" "$QINGXIU_DB_CREATE" "$QINGXIU_DB_BASELINE"; return 0; }
  mpargs=(--database "$QINGXIU_DB_NAME" --host "$QINGXIU_DB_HOST" --port "$QINGXIU_DB_PORT" --user "$QINGXIU_DB_USER")
  if [ "$exists" = 0 ]; then
    [ "$QINGXIU_DB_CREATE" = 1 ] || fail "database '$QINGXIU_DB_NAME' does not exist and QINGXIU_DB_CREATE=$QINGXIU_DB_CREATE; set QINGXIU_DB_CREATE=1 or create it manually"
    mpargs+=(--create-database)
    log "Database '$QINGXIU_DB_NAME' does not exist; migrate will create it."
  fi
  if [ "$QINGXIU_DB_BASELINE" = 1 ]; then
    mpargs+=(--baseline --yes)
    note "QINGXIU_DB_BASELINE=1: existing migrations are recorded as applied WITHOUT executing them."
  fi
  bash "$WORK/database/migrate.sh" "${mpargs[@]}" || fail "database migration failed; files were not changed. Backup: ${BACKUP_PATH:-<none>}"
}

# ---------------------------------------------------------------- rollback ----
rollback_files() {
  local reason="$1"
  printf '\n[ERROR] %s\n' "$reason" >&2
  if [ "$CHANGES_STARTED" != 1 ]; then
    printf 'No application files were changed; nothing to roll back.\n' >&2
    exit 1
  fi
  printf 'Rolling back application files from %s ...\n' "$BACKUP_PATH" >&2
  if [ -n "$BACKUP_PATH" ] && [ -f "$BACKUP_PATH/ROOT.war" ]; then
    install_file "$BACKUP_PATH/ROOT.war" "$QINGXIU_WAR_PATH" 644 || true
  else
    rm -f "$QINGXIU_WAR_PATH"
    rm -rf "$QINGXIU_WAR_UNPACK_DIR"
  fi
  if [ "$SKIP_AI" != 1 ] && [ -n "$QINGXIU_AI_DIR" ]; then
    if [ -n "$BACKUP_PATH" ] && [ -f "$BACKUP_PATH/server.mjs" ]; then
      install_file "$BACKUP_PATH/server.mjs" "$QINGXIU_AI_DIR/src/server.mjs" 644 || true
    else
      rm -f "$QINGXIU_AI_DIR/src/server.mjs"
    fi
  fi
  if [ "$NO_RESTART" != 1 ]; then
    if [ "$SKIP_AI" != 1 ] && [ -n "$QINGXIU_AI_SERVICE" ]; then
      "$QINGXIU_SYSTEMCTL" restart "$QINGXIU_AI_SERVICE" >/dev/null 2>&1 || true
    fi
    "$QINGXIU_SYSTEMCTL" restart "$QINGXIU_SERVICE" >/dev/null 2>&1 || true
    wait_health "$QINGXIU_HEALTH_URL" "Java (rolled back)" 0 30 >&2 || true
    if [ "$SKIP_AI" != 1 ] && [ -n "$QINGXIU_AI_SERVICE" ] && [ -n "$QINGXIU_AI_HEALTH_URL" ]; then
      wait_health "$QINGXIU_AI_HEALTH_URL" "AI (rolled back)" 0 20 >&2 || true
    fi
    if [ "$SKIP_SYNC" != 1 ] && [ -n "$QINGXIU_SYNC_ASSETS_CMD" ]; then
      sh -c "$QINGXIU_SYNC_ASSETS_CMD" >/dev/null 2>&1 || true
    fi
  fi
  printf 'Rollback finished (best effort). Backups: %s\n' "$BACKUP_PATH" >&2
  if [ "$SKIP_DB" != 1 ]; then
    printf 'NOTE: database migrations are NOT rolled back automatically. If required, restore the dump in %s manually.\n' "$BACKUP_PATH" >&2
  fi
  exit 1
}

# ------------------------------------------------------------------ steps ----
backup_current() {
  step "Backing up current files and database"
  local ts
  ts="$(date -u +%Y%m%d-%H%M%S)"
  BACKUP_PATH="$QINGXIU_BACKUP_DIR/pre-$ts"
  if [ "$DRY_RUN" = 1 ]; then
    printf '[DRY-RUN] mkdir -p %s\n' "$BACKUP_PATH"
    printf '[DRY-RUN] back up %s -> %s/ROOT.war (if present)\n' "$QINGXIU_WAR_PATH" "$BACKUP_PATH"
    if [ "$SKIP_AI" != 1 ]; then printf '[DRY-RUN] back up %s/src/server.mjs -> %s/server.mjs (if present)\n' "$QINGXIU_AI_DIR" "$BACKUP_PATH"; fi
    if [ "$SKIP_DB" != 1 ]; then printf '[DRY-RUN] mysqldump %s -> %s/<db>-before-migrate-%s.sql.gz (if database exists)\n' "$QINGXIU_DB_NAME" "$BACKUP_PATH" "$ts"; fi
    return 0
  fi
  mkdir -p "$BACKUP_PATH" || fail "cannot create backup directory: $BACKUP_PATH"
  chmod 700 "$BACKUP_PATH" || true
  : > "$BACKUP_PATH/.qingxiu-backup"
  if [ -f "$QINGXIU_WAR_PATH" ]; then
    cp -p "$QINGXIU_WAR_PATH" "$BACKUP_PATH/ROOT.war" || fail "cannot back up WAR"
    log "Backed up WAR -> $BACKUP_PATH/ROOT.war"
  else
    note "No existing WAR at $QINGXIU_WAR_PATH (fresh install)."
  fi
  if [ "$SKIP_AI" != 1 ] && [ -f "$QINGXIU_AI_DIR/src/server.mjs" ]; then
    mkdir -p "$BACKUP_PATH/ai-service-src"
    cp -p "$QINGXIU_AI_DIR/src/server.mjs" "$BACKUP_PATH/server.mjs" || fail "cannot back up AI server.mjs"
    log "Backed up AI server.mjs -> $BACKUP_PATH/server.mjs"
  fi
  {
    printf 'created_at=%s\n' "$(date -u +%Y-%m-%dT%H:%M:%SZ)"
    printf 'package=%s\n' "$PACKAGE"
    printf 'war_path=%s\n' "$QINGXIU_WAR_PATH"
    printf 'ai_dir=%s\n' "$QINGXIU_AI_DIR"
    printf 'skip_db=%s\n' "$SKIP_DB"
    printf 'skip_ai=%s\n' "$SKIP_AI"
  } > "$BACKUP_PATH/MANIFEST"

  if [ "$SKIP_DB" = 1 ]; then
    if [ "$DB_SEPARATE" = 1 ]; then note "Skipping database backup (separate database package)."; else note "Skipping database backup (--skip-db)."; fi
    return 0
  fi
  DB_EXISTS=0
  if db_query "SELECT 1" >/dev/null 2>"$WORK/db.err"; then
    local cnt
    cnt="$(db_query "SELECT COUNT(*) FROM information_schema.SCHEMATA WHERE SCHEMA_NAME='$QINGXIU_DB_NAME'" 2>"$WORK/db.err")" || fail "cannot inspect database: $(tr '\n' ' ' < "$WORK/db.err")"
    DB_EXISTS="$cnt"
  else
    fail "cannot connect to MySQL at ${QINGXIU_DB_HOST}:${QINGXIU_DB_PORT} as ${QINGXIU_DB_USER}: $(tr '\n' ' ' < "$WORK/db.err")"
  fi
  if [ "$DB_EXISTS" = 1 ]; then
    local dumpfile
    dumpfile="$(db_dump "$BACKUP_PATH/${QINGXIU_DB_NAME}-before-migrate-${ts}.sql")" || fail "database backup failed; aborting before any changes: $( [ -f "$WORK/dump.err" ] && tr '\n' ' ' < "$WORK/dump.err" )"
    printf 'db_dump=%s\n' "$dumpfile" >> "$BACKUP_PATH/MANIFEST"
    log "Backed up database -> $dumpfile"
  else
    note "Database '$QINGXIU_DB_NAME' does not exist; no dump needed."
    printf 'db_dump=none\n' >> "$BACKUP_PATH/MANIFEST"
  fi
}

apply_db_migrations() {
  if [ "$SKIP_DB" = 1 ]; then
    if [ "$DB_SEPARATE" = 1 ]; then
      step "Skipping database migration (handled by the separate database package)"
    else
      step "Skipping database migration (--skip-db)"
    fi
    return 0
  fi
  step "Applying database migrations"
  if [ "$DRY_RUN" = 1 ]; then
    migrate_db "$DB_EXISTS"
    return 0
  fi
  local exists="$DB_EXISTS"
  if [ "$exists" = 0 ]; then
    exists="$(db_query "SELECT COUNT(*) FROM information_schema.SCHEMATA WHERE SCHEMA_NAME='$QINGXIU_DB_NAME'")" || fail "cannot inspect database"
  fi
  migrate_db "$exists"
}

install_war() {
  step "Installing WAR"
  install_file "$WORK/app/qingxiu.war" "$QINGXIU_WAR_PATH" 644 || fail "cannot install WAR to $QINGXIU_WAR_PATH"
  if [ "$DRY_RUN" = 1 ]; then
    printf '[DRY-RUN] rm -rf %s (unpacked directory)\n' "$QINGXIU_WAR_UNPACK_DIR"
    return 0
  fi
  rm -rf "$QINGXIU_WAR_UNPACK_DIR"
  log "Installed WAR -> $QINGXIU_WAR_PATH"
}

install_ai() {
  if [ "$SKIP_AI" = 1 ]; then
    step "Skipping AI service install (--skip-ai)"
    return 0
  fi
  step "Installing AI service entry point"
  install_dir "$QINGXIU_AI_DIR" 755
  install_dir "$QINGXIU_AI_DIR/src" 755
  local ai_deps_changed=0
  if [ "$DRY_RUN" != 1 ]; then
    for f in package.json package-lock.json; do
      [ -f "$WORK/ai-service/$f" ] || continue
      if [ ! -f "$QINGXIU_AI_DIR/$f" ] || ! cmp -s "$WORK/ai-service/$f" "$QINGXIU_AI_DIR/$f"; then
        install_file "$WORK/ai-service/$f" "$QINGXIU_AI_DIR/$f" 644 || fail "cannot install ai-service/$f"
        ai_deps_changed=1
      fi
    done
    if [ "$ai_deps_changed" = 1 ]; then
      log "Updated AI package.json/package-lock.json in $QINGXIU_AI_DIR"
    fi
  else
    printf '[DRY-RUN] install ai-service package.json/package-lock.json when missing or changed\n'
  fi
  install_file "$WORK/ai-service/src/server.mjs" "$QINGXIU_AI_DIR/src/server.mjs" 644 || fail "cannot install AI server.mjs"
  if [ "$DRY_RUN" = 1 ]; then
    printf '[DRY-RUN] install AI dependencies if node_modules is missing or package files changed (QINGXIU_NPM_CI=%s)\n' "$QINGXIU_NPM_CI"
    return 0
  fi
  if [ ! -d "$QINGXIU_AI_DIR/node_modules" ] || [ "$ai_deps_changed" = 1 ]; then
    if [ "$QINGXIU_NPM_CI" = 1 ]; then
      proc_available npm || fail "ai-service/node_modules is missing or package files changed and npm is not installed; install Node.js 22.19+ and npm, or set QINGXIU_NPM_CI=0 after installing dependencies manually"
      log "Installing AI dependencies (npm ci --omit=dev) ..."
      ( cd "$QINGXIU_AI_DIR" && as_app npm ci --omit=dev --no-audit --no-fund ) || fail "npm ci failed in $QINGXIU_AI_DIR"
    else
      if [ ! -d "$QINGXIU_AI_DIR/node_modules" ]; then
        warn "ai-service/node_modules is missing and QINGXIU_NPM_CI=0; the AI service will fail to start until 'npm ci' is run as $QINGXIU_APP_USER"
      else
        warn "AI package files changed but QINGXIU_NPM_CI=0; run 'npm ci --omit=dev' in $QINGXIU_AI_DIR"
      fi
    fi
  fi
  log "Installed AI server.mjs -> $QINGXIU_AI_DIR/src/server.mjs"
}

install_avatar_dir() {
  [ -n "$QINGXIU_AVATAR_DIR" ] || return 0
  install_dir "$QINGXIU_AVATAR_DIR" 750
}

restart_and_verify() {
  step "Restarting services and verifying health"
  if [ "$NO_RESTART" = 1 ]; then
    note "--no-restart: services were not restarted and health was not verified."
    return 0
  fi
  local require_mysql=0
  if [ "$SKIP_DB" != 1 ] && [ "$QINGXIU_REQUIRE_MYSQL" = 1 ]; then require_mysql=1; fi
  CHANGES_STARTED=1

  if [ "$DRY_RUN" = 1 ]; then
    printf '[DRY-RUN] %s restart %s\n' "$QINGXIU_SYSTEMCTL" "$QINGXIU_SERVICE"
    printf '[DRY-RUN] wait for %s\n' "$QINGXIU_HEALTH_URL"
    if [ "$SKIP_SYNC" != 1 ] && [ -n "$QINGXIU_SYNC_ASSETS_CMD" ]; then printf '[DRY-RUN] sync assets: %s\n' "$QINGXIU_SYNC_ASSETS_CMD"; else printf '[DRY-RUN] asset sync skipped (not configured or --skip-sync)\n'; fi
    if [ "$SKIP_AI" != 1 ] && [ -n "$QINGXIU_AI_SERVICE" ]; then
      printf '[DRY-RUN] %s restart %s\n' "$QINGXIU_SYSTEMCTL" "$QINGXIU_AI_SERVICE"
      printf '[DRY-RUN] wait for %s\n' "$QINGXIU_AI_HEALTH_URL"
    fi
    return 0
  fi

  if [ -n "$QINGXIU_SERVICE" ]; then
    "$QINGXIU_SYSTEMCTL" restart "$QINGXIU_SERVICE" || rollback_files "failed to restart $QINGXIU_SERVICE"
    wait_health "$QINGXIU_HEALTH_URL" "Java" "$require_mysql" 60 || rollback_files "Java health check failed after deploy"
  else
    note "QINGXIU_SERVICE is empty; skipping Java restart and health check."
  fi

  if [ "$SKIP_SYNC" != 1 ] && [ -n "$QINGXIU_SYNC_ASSETS_CMD" ]; then
    log "Syncing static assets: $QINGXIU_SYNC_ASSETS_CMD"
    sh -c "$QINGXIU_SYNC_ASSETS_CMD" || rollback_files "static asset sync failed"
  elif [ "$SKIP_SYNC" = 1 ]; then
    note "Skipping asset sync (--skip-sync)."
  else
    note "QINGXIU_SYNC_ASSETS_CMD is not configured; skipping asset sync."
  fi

  if [ "$SKIP_AI" != 1 ] && [ -n "$QINGXIU_AI_SERVICE" ]; then
    "$QINGXIU_SYSTEMCTL" restart "$QINGXIU_AI_SERVICE" || rollback_files "failed to restart $QINGXIU_AI_SERVICE"
    if [ -n "$QINGXIU_AI_HEALTH_URL" ]; then
      wait_health "$QINGXIU_AI_HEALTH_URL" "AI" 0 30 || rollback_files "AI health check failed after deploy"
    fi
  elif [ "$SKIP_AI" != 1 ]; then
    note "QINGXIU_AI_SERVICE is empty; skipping AI restart and health check."
  fi
}

prune_backups() {
  local keep="$QINGXIU_BACKUP_KEEP" dir n=0
  case "$keep" in ''|*[!0-9]*) return 0 ;; esac
  [ "$keep" -gt 0 ] || return 0
  [ -d "$QINGXIU_BACKUP_DIR" ] || return 0
  while IFS= read -r dir; do
    [ -n "$dir" ] || continue
    n=$((n + 1))
    if [ "$n" -gt "$keep" ] && [ -f "$dir/.qingxiu-backup" ]; then
      rm -rf "$dir" && log "Pruned old backup: $dir"
    fi
  done <<EOF
$(ls -1dt "$QINGXIU_BACKUP_DIR"/pre-* 2>/dev/null)
EOF
}

main() {
  parse_args "$@"
  # Server-side migration credentials (optional) then the uploaded env file.
  # Env files are loaded before defaults are derived so paths such as
  # QINGXIU_WAR_PATH and QINGXIU_AI_DIR follow an overridden APP_HOME/TOMCAT_HOME.
  if [ -f "${QINGXIU_DB_ENV_FILE:-/etc/qingxiu/db-migrate.env}" ]; then
    load_env_file "${QINGXIU_DB_ENV_FILE:-/etc/qingxiu/db-migrate.env}"
  fi
  load_env_file "$ENV_FILE"
  set_defaults
  if [ "$SKIP_DB" != 1 ] && [ -n "${QINGXIU_DB_PASSWORD:-}" ] && [ -z "${MYSQL_PWD+x}" ]; then
    export MYSQL_PWD="$QINGXIU_DB_PASSWORD"
  fi

  validate_environment
  if [ "$DRY_RUN" = 1 ]; then
    step "Dry-run plan (no changes will be made)"
    log "1. Back up current WAR/server.mjs (and database when included) to $QINGXIU_BACKUP_DIR/pre-<timestamp>/"
    if [ "$DB_SEPARATE" = 1 ]; then log "2. Database: not in this website package; use the separate database package"; elif [ "$SKIP_DB" = 1 ]; then log "2. Database: skipped (--skip-db)"; else log "2. Database: backup (if exists), then apply pending migrations (create=$QINGXIU_DB_CREATE baseline=$QINGXIU_DB_BASELINE)"; fi
    log "3. Install WAR -> $QINGXIU_WAR_PATH; remove unpacked $QINGXIU_WAR_UNPACK_DIR"
    if [ "$SKIP_AI" = 1 ]; then log "4. AI service: skipped (--skip-ai)"; else log "4. Install AI entry -> $QINGXIU_AI_DIR/src/server.mjs"; fi
    if [ "$NO_RESTART" = 1 ]; then
      log "5. Services: not restarted (--no-restart)"
    else
      log "5. Restart ${QINGXIU_SERVICE:-<none>}${QINGXIU_AI_SERVICE:+/$QINGXIU_AI_SERVICE}, wait for health"
      if [ "$SKIP_SYNC" = 1 ] || [ -z "$QINGXIU_SYNC_ASSETS_CMD" ]; then log "6. Asset sync: skipped"; else log "6. Asset sync: $QINGXIU_SYNC_ASSETS_CMD"; fi
      log "7. Automatic file rollback if health/restart/sync fails (database is not auto-restored)"
    fi
    BACKUP_PATH="$QINGXIU_BACKUP_DIR/pre-<timestamp>"
    log "Dry run complete. No files, services or databases were changed."
    return 0
  fi

  backup_current || fail "backup failed; no application files were changed"
  CHANGES_STARTED=1
  apply_db_migrations || exit 1
  install_war || rollback_files "WAR installation failed"
  install_ai || rollback_files "AI service installation failed"
  install_avatar_dir || rollback_files "cannot prepare avatar directory"
  restart_and_verify
  prune_backups
  step "Deployment complete"
  log "Release installed from: $PACKAGE"
  log "Backup saved at       : $BACKUP_PATH"
  log "Services checked      : ${QINGXIU_SERVICE:-<none>}${QINGXIU_AI_SERVICE:+/$QINGXIU_AI_SERVICE}"
  log "Roll back files with  : sudo bash deploy/remote-rollback.sh --backup $BACKUP_PATH --env <env-file>"
  if [ "$DB_SEPARATE" = 1 ]; then
    log "Database: no changes (separate database package)."
  else
    log "Database rollback is manual; see the dump listed in $BACKUP_PATH/MANIFEST."
  fi
}

trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM
main "$@"
