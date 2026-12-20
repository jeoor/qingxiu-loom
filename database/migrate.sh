#!/usr/bin/env bash
# Qingxiu DNA SQL migration runner (MySQL 8.0.16+).
#
# - Applies database/[0-9][0-9][0-9]_*.sql in filename order.
# - Tracks applied files in the metadata table `schema_migrations`
#   (filename, sha256 checksum, UTC applied_at). It never touches business tables beyond
#   executing the SQL files themselves.
# - 002_demo_seed.sql is a manual, isolated SIMULATED demo fixture and is never run here.
# - Checksums are SHA-256 over the file text with CRLF normalized to LF, so Windows/Linux
#   checkouts of the same file agree.
# - Passwords are read from MYSQL_PWD, a --defaults-file, or an interactive prompt.
#   They are never accepted on the command line and never printed.
#
# Examples:
#   ./database/migrate.sh --dry-run --database qingxiu_dna --user root
#   MYSQL_PWD='...' ./database/migrate.sh --database qingxiu_dna --user qingxiu_admin --create-database
#   MYSQL_PWD='...' ./database/migrate.sh --database qingxiu_dna --user root --baseline --yes
#   MYSQL_PWD='...' ./database/migrate.sh --database qingxiu_dna --user root --backup-dir .runtime/backups
#
# Exit codes: 0 success (or clean dry-run), 1 error / validation failure / drift.
# Requires: bash 3.2+, mysql client. mysqldump is required only for --backup-dir; gzip is optional.

set -euo pipefail
LC_ALL=C

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
MYSQL_BIN="${MYSQL_BIN:-mysql}"
MYSQLDUMP_BIN="${MYSQLDUMP_BIN:-mysqldump}"

HOST="${MIGRATE_HOST:-127.0.0.1}"
PORT="${MIGRATE_PORT:-3306}"
USER_NAME="${MIGRATE_USER:-root}"
DB_NAME="${MIGRATE_DATABASE:-qingxiu_dna}"
SOCKET=""
DEFAULTS_FILE="${MIGRATE_DEFAULTS_FILE:-}"
BACKUP_DIR="${MIGRATE_BACKUP_DIR:-}"

DRY_RUN=0
BASELINE=0
YES=0
CREATE_DATABASE=0
ALLOW_MISMATCH=0
LIST_ONLY=0
THROUGH=""

TMP_DIR=""
PASSWORD_PROMPTED=0
QUERY_ERR=""
BACKUP_FILE=""
MSQL_ARGS=()

log()  { printf '%s\n' "$*"; }
note() { printf '[NOTE] %s\n' "$*"; }
warn() { printf '[WARN] %s\n' "$*" >&2; }
fail() { printf '[ERROR] %s\n' "$*" >&2; exit 1; }

cleanup() {
  if [ -n "$TMP_DIR" ] && [ -d "$TMP_DIR" ]; then
    rm -rf "$TMP_DIR"
  fi
  if [ "$PASSWORD_PROMPTED" = 1 ]; then
    unset MYSQL_PWD 2>/dev/null || true
  fi
}

usage() {
  cat <<'USAGE'
Usage: database/migrate.sh [options]

Applies managed SQL migrations in order and records them in `schema_migrations`.
`002_demo_seed.sql` is excluded on purpose (manual DEMO fixture only).

Options:
  --dry-run                 Show the plan; make no writes (no schema_migrations, no backup).
  --baseline                Record existing migration files as applied WITHOUT executing them.
                            Use only when the database schema is already known to be current.
  --through FILE            With --baseline: only record files up to and including FILE.
  --yes, -y                 Skip the interactive confirmation for --baseline.
  --create-database         Create the target database (utf8mb4 / utf8mb4_0900_ai_ci) if missing.
  --database NAME           Database name (default: qingxiu_dna; env MIGRATE_DATABASE).
  --host HOST               MySQL host (default: 127.0.0.1; env MIGRATE_HOST).
  --port PORT               MySQL port (default: 3306; env MIGRATE_PORT).
  --user USER               MySQL user (default: root; env MIGRATE_USER).
  --socket PATH             Unix socket path (overrides --host/--port).
  --defaults-file FILE      Extra MySQL option file (passed as --defaults-extra-file).
  --backup-dir DIR          Dump the database with mysqldump before applying pending migrations.
  --allow-checksum-mismatch Continue when an already-applied file changed; accept its new checksum.
  --list                    List managed migration files and checksums; no database connection.
  -h, --help                Show this help.

Password:
  Set MYSQL_PWD in the environment, use --defaults-file, or run interactively and enter it at
  the prompt. Passwords are never accepted as command-line arguments and are never logged.

Examples:
  ./database/migrate.sh --dry-run --database qingxiu_dna --user root
  MYSQL_PWD='***' ./database/migrate.sh --database qingxiu_dna --user root --create-database
  MYSQL_PWD='***' ./database/migrate.sh --database qingxiu_dna --user root --baseline --yes
  MYSQL_PWD='***' ./database/migrate.sh --database qingxiu_dna --user root --backup-dir ./backups
USAGE
}

need_value() {
  if [ "$#" -lt 2 ] || [ -z "$2" ]; then
    fail "option $1 requires a value (try --help)"
  fi
}

parse_args() {
  while [ "$#" -gt 0 ]; do
    case "$1" in
      -h|--help) usage; exit 0 ;;
      --dry-run) DRY_RUN=1; shift ;;
      --baseline) BASELINE=1; shift ;;
      --yes|-y) YES=1; shift ;;
      --create-database) CREATE_DATABASE=1; shift ;;
      --allow-checksum-mismatch) ALLOW_MISMATCH=1; shift ;;
      --list) LIST_ONLY=1; shift ;;
      --database) need_value "$@"; DB_NAME="$2"; shift 2 ;;
      --database=*) DB_NAME="${1#*=}"; shift ;;
      --host) need_value "$@"; HOST="$2"; shift 2 ;;
      --host=*) HOST="${1#*=}"; shift ;;
      --port) need_value "$@"; PORT="$2"; shift 2 ;;
      --port=*) PORT="${1#*=}"; shift ;;
      --user) need_value "$@"; USER_NAME="$2"; shift 2 ;;
      --user=*) USER_NAME="${1#*=}"; shift ;;
      --socket) need_value "$@"; SOCKET="$2"; shift 2 ;;
      --socket=*) SOCKET="${1#*=}"; shift ;;
      --defaults-file) need_value "$@"; DEFAULTS_FILE="$2"; shift 2 ;;
      --defaults-file=*) DEFAULTS_FILE="${1#*=}"; shift ;;
      --backup-dir) need_value "$@"; BACKUP_DIR="$2"; shift 2 ;;
      --backup-dir=*) BACKUP_DIR="${1#*=}"; shift ;;
      --through) need_value "$@"; THROUGH="$2"; shift 2 ;;
      --through=*) THROUGH="${1#*=}"; shift ;;
      --) shift; break ;;
      -*) fail "unknown option: $1 (try --help)" ;;
      *) fail "unexpected argument: $1 (try --help)" ;;
    esac
  done
  if [ "$#" -gt 0 ]; then
    fail "unexpected argument: $1 (try --help)"
  fi
}

validate_args() {
  if ! [[ "$DB_NAME" =~ ^[A-Za-z0-9_]+$ ]]; then
    fail "--database must contain only letters, digits and underscores: $DB_NAME"
  fi
  case "$PORT" in
    ''|*[!0-9]*) fail "--port must be a number: $PORT" ;;
  esac
  if [ "$PORT" -lt 1 ] || [ "$PORT" -gt 65535 ]; then
    fail "--port must be between 1 and 65535: $PORT"
  fi
  if [ -n "$THROUGH" ] && [ "$BASELINE" != 1 ]; then
    fail "--through is only valid together with --baseline"
  fi
  if [ "$BASELINE" = 1 ] && [ "$DRY_RUN" = 1 ]; then
    fail "--baseline and --dry-run cannot be combined"
  fi
  if [ -n "$DEFAULTS_FILE" ] && [ ! -f "$DEFAULTS_FILE" ]; then
    fail "defaults file not found: $DEFAULTS_FILE"
  fi
}

FILES=()
TARGET_FILES=()
SEED_SKIPPED=0

build_file_list() {
  local path base
  for path in "$SCRIPT_DIR"/[0-9][0-9][0-9]_*.sql; do
    [ -f "$path" ] || continue
    base="${path##*/}"
    if [ "$base" = "002_demo_seed.sql" ]; then
      SEED_SKIPPED=1
      continue
    fi
    if ! [[ "$base" =~ ^[0-9]{3}_[a-z0-9_]+\.sql$ ]]; then
      fail "unexpected migration filename: $base (expected NNN_lower_snake.sql)"
    fi
    FILES+=("$base")
  done
  if [ "${#FILES[@]}" -eq 0 ]; then
    fail "no migration files found in $SCRIPT_DIR"
  fi
  if [ -n "$THROUGH" ]; then
    local found=0 f
    for f in "${FILES[@]}"; do
      TARGET_FILES+=("$f")
      if [ "$f" = "$THROUGH" ]; then
        found=1
        break
      fi
    done
    if [ "$found" != 1 ]; then
      fail "--through must name a managed migration file (for example 018_site_command_plan.sql): $THROUGH"
    fi
  else
    TARGET_FILES=("${FILES[@]}")
  fi
}

checksum_file() {
  local file="$1"
  if command -v sha256sum >/dev/null 2>&1; then
    tr -d '\r' < "$file" | sha256sum | awk '{print $1}'
  elif command -v shasum >/dev/null 2>&1; then
    tr -d '\r' < "$file" | shasum -a 256 | awk '{print $1}'
  elif command -v openssl >/dev/null 2>&1; then
    tr -d '\r' < "$file" | openssl dgst -sha256 | awk '{print $NF}'
  elif command -v python3 >/dev/null 2>&1; then
    python3 -c 'import hashlib,sys; d=open(sys.argv[1],"rb").read().replace(b"\r\n",b"\n"); print(hashlib.sha256(d).hexdigest())' "$file"
  elif command -v python >/dev/null 2>&1; then
    python -c 'import hashlib,sys; d=open(sys.argv[1],"rb").read().replace(b"\r\n",b"\n"); print(hashlib.sha256(d).hexdigest())' "$file"
  else
    fail "no SHA-256 tool found (need sha256sum, shasum, openssl or python3)"
  fi
}

list_migrations() {
  local f sum
  log "Managed migrations in $SCRIPT_DIR (002_demo_seed.sql is manual and excluded):"
  for f in "${FILES[@]}"; do
    sum="$(checksum_file "$SCRIPT_DIR/$f")" || exit 1
    printf '  %-40s sha256 %s\n' "$f" "$sum"
  done
  if [ "$SEED_SKIPPED" = 1 ]; then
    log "  (skipped) 002_demo_seed.sql - manual DEMO seed, never applied by this tool"
  fi
}

prepare_mysql_args() {
  if ! command -v "$MYSQL_BIN" >/dev/null 2>&1; then
    fail "mysql client not found: $MYSQL_BIN (install MySQL client or set MYSQL_BIN)"
  fi
  MSQL_ARGS=()
  if [ -n "$DEFAULTS_FILE" ]; then
    MSQL_ARGS+=("--defaults-extra-file=$DEFAULTS_FILE")
  fi
  if [ -n "$SOCKET" ]; then
    MSQL_ARGS+=("--socket=$SOCKET")
  else
    MSQL_ARGS+=("-h" "$HOST" "-P" "$PORT")
  fi
  MSQL_ARGS+=("-u" "$USER_NAME" "--default-character-set=utf8mb4")
}

prepare_password() {
  if [ -n "$DEFAULTS_FILE" ]; then
    return 0
  fi
  if [ -z "${MYSQL_PWD+x}" ] && [ -t 0 ]; then
    printf 'MySQL password for %s@%s (leave empty to rely on socket / option file): ' "$USER_NAME" "$HOST" >&2
    IFS= read -r -s MYSQL_PWD || MYSQL_PWD=""
    printf '\n' >&2
    export MYSQL_PWD
    PASSWORD_PROMPTED=1
  fi
}

query() {
  local sql="$1" out
  if ! out=$("$MYSQL_BIN" "${MSQL_ARGS[@]}" --batch --skip-column-names -e "$sql" 2>"$TMP_DIR/query.err"); then
    return 1
  fi
  printf '%s' "$out"
}

query_db() {
  local sql="$1" out
  if ! out=$("$MYSQL_BIN" "${MSQL_ARGS[@]}" --batch --skip-column-names -e "$sql" "$DB_NAME" 2>"$TMP_DIR/query.err"); then
    return 1
  fi
  printf '%s' "$out"
}

read_err() {
  if [ -f "$TMP_DIR/query.err" ]; then
    tr '\n' ' ' < "$TMP_DIR/query.err" | sed 's/[[:space:]]*$//'
  fi
}

ensure_migrations_table() {
  if ! query_db "CREATE TABLE IF NOT EXISTS schema_migrations (
  filename VARCHAR(255) NOT NULL,
  checksum CHAR(64) CHARACTER SET ascii NOT NULL,
  applied_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (filename)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4" >/dev/null; then
    fail "cannot create schema_migrations: $(read_err)"
  fi
}

get_applied_record() {
  local name="$1"
  query_db "SELECT CONCAT(checksum,'|',DATE_FORMAT(applied_at,'%Y-%m-%dT%H:%i:%sZ')) FROM schema_migrations WHERE filename='$name'"
}

record_migration() {
  local name="$1" sum="$2"
  if ! [[ "$name" =~ ^[0-9]{3}_[a-z0-9_]+\.sql$ ]]; then
    fail "refusing to record unexpected filename: $name"
  fi
  if ! [[ "$sum" =~ ^[0-9a-f]{64}$ ]]; then
    fail "refusing to record invalid checksum for $name"
  fi
  if ! query_db "INSERT INTO schema_migrations (filename, checksum, applied_at) VALUES ('$name', '$sum', UTC_TIMESTAMP(3))" >/dev/null; then
    fail "cannot record $name in schema_migrations: $(read_err)"
  fi
}

apply_sql_file() {
  local name="$1" file="$2"
  : > "$TMP_DIR/sql.out"
  : > "$TMP_DIR/sql.err"
  if ! "$MYSQL_BIN" "${MSQL_ARGS[@]}" "$DB_NAME" < "$file" >"$TMP_DIR/sql.out" 2>"$TMP_DIR/sql.err"; then
    printf '\n' >&2
    printf '[ERROR] migration failed: %s\n' "$name" >&2
    if [ -s "$TMP_DIR/sql.err" ]; then
      printf -- '--- mysql stderr ---\n' >&2
      tail -n 20 "$TMP_DIR/sql.err" >&2
    fi
    if [ -s "$TMP_DIR/sql.out" ]; then
      printf -- '--- mysql stdout (tail) ---\n' >&2
      tail -n 10 "$TMP_DIR/sql.out" >&2
    fi
    printf 'The file is NOT recorded in schema_migrations. MySQL DDL is not transactional;\n' >&2
    printf 'restore the backup if needed, fix the cause, then re-run. See database/README.md.\n' >&2
    return 1
  fi
}

mysqldump_supports_no_tablespaces() {
  "$MYSQLDUMP_BIN" --help 2>/dev/null | grep -q -- '--no-tablespaces'
}

backup_database() {
  local dir="$1" ts target
  if ! command -v "$MYSQLDUMP_BIN" >/dev/null 2>&1; then
    fail "mysqldump not found: $MYSQLDUMP_BIN (install the MySQL client or omit --backup-dir)"
  fi
  mkdir -p "$dir" || fail "cannot create backup directory: $dir"
  ts="$(date -u +%Y%m%d-%H%M%S)"
  local pargs
  pargs=()
  if [ -n "$DEFAULTS_FILE" ]; then
    pargs+=("--defaults-extra-file=$DEFAULTS_FILE")
  fi
  if [ -n "$SOCKET" ]; then
    pargs+=("--socket=$SOCKET")
  else
    pargs+=("-h" "$HOST" "-P" "$PORT")
  fi
  pargs+=("-u" "$USER_NAME" "--default-character-set=utf8mb4" "--single-transaction" "--quick" "--set-gtid-purged=OFF")
  if mysqldump_supports_no_tablespaces; then
    pargs+=("--no-tablespaces")
  fi
  pargs+=("$DB_NAME")
  if command -v gzip >/dev/null 2>&1; then
    target="$dir/${DB_NAME}-before-migrate-${ts}.sql.gz"
    if ! "$MYSQLDUMP_BIN" "${pargs[@]}" 2>"$TMP_DIR/dump.err" | gzip -c > "$target"; then
      rm -f "$target"
      fail "database backup failed: $(tr '\n' ' ' < "$TMP_DIR/dump.err")"
    fi
  else
    target="$dir/${DB_NAME}-before-migrate-${ts}.sql"
    if ! "$MYSQLDUMP_BIN" "${pargs[@]}" > "$target" 2>"$TMP_DIR/dump.err"; then
      rm -f "$target"
      fail "database backup failed: $(tr '\n' ' ' < "$TMP_DIR/dump.err")"
    fi
  fi
  if [ ! -s "$target" ]; then
    rm -f "$target"
    fail "database backup produced an empty file; aborting before any migration"
  fi
  BACKUP_FILE="$target"
  log "[BACKUP]  $target"
}

connect_and_inspect() {
  DB_EXISTS=0
  MIG_TABLE_EXISTS=0
  if ! query "SELECT 1" >/dev/null; then
    fail "cannot connect to MySQL at ${HOST}:${PORT} as ${USER_NAME}: $(read_err). Check --host/--port/--user and set MYSQL_PWD or --defaults-file."
  fi
  if ! DB_EXISTS="$(query "SELECT COUNT(*) FROM information_schema.SCHEMATA WHERE SCHEMA_NAME='$DB_NAME'")"; then
    fail "cannot inspect databases: $(read_err)"
  fi
  case "$DB_EXISTS" in 0|1) ;; *) fail "unexpected schema lookup result: $DB_EXISTS" ;; esac
  if [ "$DB_EXISTS" = 1 ]; then
    if ! MIG_TABLE_EXISTS="$(query "SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA='$DB_NAME' AND TABLE_NAME='schema_migrations'")"; then
      fail "cannot inspect schema_migrations: $(read_err)"
    fi
    case "$MIG_TABLE_EXISTS" in 0|1) ;; *) fail "unexpected table lookup result: $MIG_TABLE_EXISTS" ;; esac
  fi
}

run_list() {
  list_migrations
  exit 0
}

run_baseline() {
  connect_and_inspect
  if [ "$DB_EXISTS" != 1 ]; then
    fail "database '$DB_NAME' does not exist; --baseline needs an existing database (use --create-database with a normal run for a fresh install)"
  fi
  if [ "$YES" != 1 ]; then
    if [ ! -t 0 ]; then
      fail "--baseline needs confirmation; re-run with --yes in non-interactive shells"
    fi
    printf 'This will mark %d migration file(s) as applied WITHOUT executing them in database "%s".\nType "baseline" to continue: ' "${#TARGET_FILES[@]}" "$DB_NAME" >&2
    IFS= read -r answer || answer=""
    if [ "$answer" != "baseline" ]; then
      fail "baseline cancelled"
    fi
  fi
  if [ "$MIG_TABLE_EXISTS" != 1 ]; then
    ensure_migrations_table
    MIG_TABLE_EXISTS=1
  fi
  local recorded=0 skipped=0 accepted=0 f sum rec stored
  for f in "${TARGET_FILES[@]}"; do
    sum="$(checksum_file "$SCRIPT_DIR/$f")" || exit 1
    if ! rec="$(get_applied_record "$f")"; then
      fail "cannot read schema_migrations: $(read_err)"
    fi
    if [ -n "$rec" ]; then
      stored="${rec%%|*}"
      if [ "$stored" = "$sum" ]; then
        skipped=$((skipped + 1))
        log "[SKIP]     $f (already recorded)"
      elif [ "$ALLOW_MISMATCH" = 1 ]; then
        if ! query_db "UPDATE schema_migrations SET checksum='$sum' WHERE filename='$f'" >/dev/null; then
          fail "cannot update checksum for $f: $(read_err)"
        fi
        accepted=$((accepted + 1))
        log "[ACCEPT]   $f (checksum updated to ${sum:0:12})"
      else
        fail "already recorded migration differs from the file on disk: $f (recorded ${stored:0:12}, current ${sum:0:12}); pass --allow-checksum-mismatch after review"
      fi
    else
      record_migration "$f" "$sum"
      recorded=$((recorded + 1))
      log "[BASELINE] $f (sha256 ${sum:0:12})"
    fi
  done
  log "Baseline complete: $recorded recorded, $skipped already present, $accepted checksum update(s). No SQL was executed."
  exit 0
}

run_dry_run() {
  connect_and_inspect
  local f sum rec stored when pending=0 applied=0 drift=0
  if [ "$DB_EXISTS" = 0 ]; then
    if [ "$CREATE_DATABASE" != 1 ]; then
      fail "database '$DB_NAME' does not exist; a real run needs --create-database (or create it manually)"
    fi
    log "[CREATE]   database '$DB_NAME' would be created (utf8mb4 / utf8mb4_0900_ai_ci)"
  fi
  DRIFT_FILES=()
  DRIFT_SUMS=()
  for f in "${TARGET_FILES[@]}"; do
    sum="$(checksum_file "$SCRIPT_DIR/$f")" || exit 1
    rec=""
    if [ "$DB_EXISTS" = 1 ] && [ "$MIG_TABLE_EXISTS" = 1 ]; then
      if ! rec="$(get_applied_record "$f")"; then
        fail "cannot read schema_migrations: $(read_err)"
      fi
    fi
    if [ -n "$rec" ]; then
      stored="${rec%%|*}"
      when="${rec#*|}"
      if [ "$stored" = "$sum" ]; then
        applied=$((applied + 1))
        log "[SKIP]     $f (applied $when)"
      else
        drift=$((drift + 1))
        DRIFT_FILES+=("$f")
        DRIFT_SUMS+=("$sum")
        log "[DRIFT]    $f (recorded ${stored:0:12}, current ${sum:0:12})"
      fi
    else
      pending=$((pending + 1))
      log "[APPLY]    $f (sha256 ${sum:0:12})"
    fi
  done
  if [ "$SEED_SKIPPED" = 1 ]; then
    note "002_demo_seed.sql is manual (isolated SIMULATED demo fixture) and is never applied by migrate."
  fi
  if [ "$drift" -gt 0 ]; then
    if [ "$ALLOW_MISMATCH" = 1 ]; then
      note "Checksum drift accepted with --allow-checksum-mismatch; a real run would update the recorded checksum(s)."
    else
      fail "dry run found $drift checksum drift(s). Applied migration files must not be edited; restore the original file or review and pass --allow-checksum-mismatch."
    fi
  fi
  log "Dry run complete: $pending pending, $applied already applied, $drift drift(s), no changes written."
  exit 0
}

run_apply() {
  connect_and_inspect
  local f sum rec stored when pending=0 applied=0 drift=0 created_db=0
  PENDING=()
  PENDING_SUMS=()
  DRIFT_FILES=()
  DRIFT_SUMS=()
  for f in "${TARGET_FILES[@]}"; do
    sum="$(checksum_file "$SCRIPT_DIR/$f")" || exit 1
    rec=""
    if [ "$DB_EXISTS" = 1 ] && [ "$MIG_TABLE_EXISTS" = 1 ]; then
      if ! rec="$(get_applied_record "$f")"; then
        fail "cannot read schema_migrations: $(read_err)"
      fi
    fi
    if [ -n "$rec" ]; then
      stored="${rec%%|*}"
      if [ "$stored" = "$sum" ]; then
        applied=$((applied + 1))
      else
        drift=$((drift + 1))
        DRIFT_FILES+=("$f")
        DRIFT_SUMS+=("$sum")
        if [ "$ALLOW_MISMATCH" != 1 ]; then
          fail "already-applied migration differs from the file on disk: $f (recorded ${stored:0:12}, current ${sum:0:12}). Applied migrations must not be edited; restore the original file, or review and re-run with --allow-checksum-mismatch."
        fi
      fi
    else
      PENDING+=("$f")
      PENDING_SUMS+=("$sum")
    fi
  done

  if [ "$DB_EXISTS" = 0 ]; then
    if [ "$CREATE_DATABASE" != 1 ]; then
      fail "database '$DB_NAME' does not exist; pass --create-database to create it, or create it manually (utf8mb4)"
    fi
    if ! query "CREATE DATABASE \`$DB_NAME\` CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci" >/dev/null; then
      fail "cannot create database '$DB_NAME': $(read_err)"
    fi
    log "[CREATE]   database '$DB_NAME' created (utf8mb4 / utf8mb4_0900_ai_ci)"
    created_db=1
    DB_EXISTS=1
  fi

  ensure_migrations_table
  MIG_TABLE_EXISTS=1

  if [ "$drift" -gt 0 ]; then
    local i=0 df ds
    while [ "$i" -lt "${#DRIFT_FILES[@]}" ]; do
      df="${DRIFT_FILES[$i]}"
      ds="${DRIFT_SUMS[$i]}"
      if ! query_db "UPDATE schema_migrations SET checksum='$ds' WHERE filename='$df'" >/dev/null; then
        fail "cannot update checksum for $df: $(read_err)"
      fi
      log "[ACCEPT]   $df (recorded checksum updated to ${ds:0:12})"
      i=$((i + 1))
    done
  fi

  if [ "${#PENDING[@]}" -eq 0 ]; then
    log "Database '$DB_NAME' is up to date: $applied migration(s) already applied, 0 pending."
    exit 0
  fi

  if [ -n "$BACKUP_DIR" ]; then
    if [ "$created_db" = 1 ]; then
      note "Database was just created; skipping pre-migration backup."
    else
      backup_database "$BACKUP_DIR"
    fi
  else
    warn "No --backup-dir given; consider backing up before applying ${#PENDING[@]} pending migration(s) (mysqldump)."
  fi

  local i=0
  log "Applying ${#PENDING[@]} pending migration(s) to database '$DB_NAME':"
  while [ "$i" -lt "${#PENDING[@]}" ]; do
    f="${PENDING[$i]}"
    sum="${PENDING_SUMS[$i]}"
    log "==> $f"
    if ! apply_sql_file "$f" "$SCRIPT_DIR/$f"; then
      exit 1
    fi
    if ! record_migration "$f" "$sum"; then
      fail "$f was executed but could not be recorded in schema_migrations. Inspect the database and schema_migrations manually before re-running."
    fi
    log "[OK]       $f"
    i=$((i + 1))
  done
  log "Migration complete: applied ${#PENDING[@]}, already applied $applied. Database '$DB_NAME'."
  exit 0
}

main() {
  parse_args "$@"
  validate_args
  build_file_list
  if [ "$LIST_ONLY" = 1 ]; then
    run_list
  fi
  prepare_mysql_args
  prepare_password
  TMP_DIR="$(mktemp -d "${TMPDIR:-/tmp}/qingxiu-migrate.XXXXXX")" || fail "cannot create a temporary directory"
  if [ "$BASELINE" = 1 ]; then
    run_baseline
  elif [ "$DRY_RUN" = 1 ]; then
    run_dry_run
  else
    run_apply
  fi
}

trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM
main "$@"
