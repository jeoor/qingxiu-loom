#!/usr/bin/env bash
# Qingxiu DNA release builder + remote deployer (client side; Unix / macOS / Git Bash).
#
# Quick start:
#   cp deploy/deploy.env.example deploy/deploy.env   # edit host/user/key
#   ./deploy/deploy.sh --dry-run                     # preview
#   ./deploy/deploy.sh                               # build + upload + install
#
# The script:
#   1. Compiles Java with scripts/bootstrap.py, builds app/qingxiu.war from
#      src/main/webapp + target/classes + .tools/lib/*.jar, and packages the WAR,
#      ai-service entry files, local start/stop/status scripts, runtime/lib,
#      config template, SQL migrations and remote scripts into one tarball under
#      .runtime/deploy/releases/ (older local releases are kept as backups).
#   2. Uploads the package and a generated remote env (mode 600) to the server.
#   3. Runs deploy/remote-install.sh on the server via SSH (sudo -n by default).
#
# Options:
#   --dry-run           Print the plan; no build, upload, or remote change.
#   --skip-build        Reuse the latest local release (or --package FILE) instead of building.
#   --build-only        Build/select the package locally and exit; no remote access needed.
#   --package FILE      Use an existing release tarball (implies --skip-build).
#   --skip-db           Forward --skip-db to remote-install (no DB backup/migration).
#   --skip-ai           Forward --skip-ai (do not touch the AI service).
#   --skip-sync         Forward --skip-sync (do not run the static asset sync command).
#   --rollback TARGET   Restore files on the server from a backup dir (pre-<timestamp> or absolute path).
#   --env FILE          Config file (default: deploy/deploy.env; env QINGXIU_DEPLOY_ENV).
#   -h, --help          Show help.
#
# Exit codes: 0 success, 1 failure, 2 usage error. Requires: bash 3.2+, ssh, scp, tar, curl;
# build needs python3 + JDK 17+ (java/javac/jar). Secrets are never echoed.

set -u
LC_ALL=C

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT="$(cd "$SCRIPT_DIR/.." && pwd)"

ENV_FILE="${QINGXIU_DEPLOY_ENV:-$ROOT/deploy/deploy.env}"
RELEASE_ID=""
PACKAGE=""
REMOTE_ENV_LOCAL=""
TMP_DIR=""

DRY_RUN=0
SKIP_BUILD=0
BUILD_ONLY=0
SKIP_DB=0
SKIP_AI=0
SKIP_SYNC=0
ROLLBACK=""

# deploy.env values (defaults filled by load_config)
DEPLOY_HOST=""
DEPLOY_USER=""
DEPLOY_PORT=22
DEPLOY_SSH_KEY=""
DEPLOY_REMOTE_STAGING="/tmp/qingxiu-deploy"
DEPLOY_USE_SUDO=1
DEPLOY_SSH_STRICT_HOST_KEY_CHECKING="accept-new"
QINGXIU_LOCAL_KEEP=5
DEPLOY_KEEP_STAGING=0

SSH_ARGS=()
SCP_ARGS=()
DEPLOY_TARGET=""

log()  { printf '[deploy] %s\n' "$*"; }
step() { printf '\n== %s ==\n' "$*"; }
warn() { printf '[deploy][WARN] %s\n' "$*" >&2; }
fail() { printf '[deploy][ERROR] %s\n' "$*" >&2; exit 1; }
usage_err() { printf '[deploy][ERROR] %s (try --help)\n' "$*" >&2; exit 2; }

usage() {
  cat <<'USAGE'
Usage: deploy/deploy.sh [options]

  --dry-run           Print the plan; no build, upload, or remote change.
  --skip-build        Reuse the latest local release (or --package FILE) instead of building.
  --build-only        Build/select the package locally and exit (no remote access needed).
  --package FILE      Use an existing release tarball (implies --skip-build).
  --skip-db           Forward --skip-db to remote-install (no DB backup/migration).
  --skip-ai           Forward --skip-ai (do not touch the AI service).
  --skip-sync         Forward --skip-sync (do not run static asset sync).
  --rollback TARGET   Restore files from a backup dir (pre-<timestamp> or absolute path).
  --env FILE          Config file (default: deploy/deploy.env; env QINGXIU_DEPLOY_ENV).
  -h, --help          Show help.

Quick start:
  cp deploy/deploy.env.example deploy/deploy.env   # set DEPLOY_HOST, DEPLOY_USER, DEPLOY_SSH_KEY
  ./deploy/deploy.sh --dry-run
  ./deploy/deploy.sh

The package is written to .runtime/deploy/releases/qingxiu-<timestamp>-<sha>.tar.gz.
Remote installs back up WAR/server.mjs/DB into /opt/qingxiu/backups/pre-<timestamp>/ and
roll back files automatically if restart, health checks or asset sync fail.
USAGE
}

cleanup() {
  if [ -n "$TMP_DIR" ] && [ -d "$TMP_DIR" ]; then rm -rf "$TMP_DIR"; fi
}
trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM

parse_args() {
  while [ "$#" -gt 0 ]; do
    case "$1" in
      --dry-run) DRY_RUN=1; shift ;;
      --skip-build) SKIP_BUILD=1; shift ;;
      --build-only) BUILD_ONLY=1; shift ;;
      --skip-db) SKIP_DB=1; shift ;;
      --skip-ai) SKIP_AI=1; shift ;;
      --skip-sync) SKIP_SYNC=1; shift ;;
      --package) [ "$#" -ge 2 ] || usage_err "--package requires a value"; PACKAGE="$2"; SKIP_BUILD=1; shift 2 ;;
      --package=*) PACKAGE="${1#*=}"; SKIP_BUILD=1; shift ;;
      --rollback) [ "$#" -ge 2 ] || usage_err "--rollback requires a value"; ROLLBACK="$2"; shift 2 ;;
      --rollback=*) ROLLBACK="${1#*=}"; shift ;;
      --env) [ "$#" -ge 2 ] || usage_err "--env requires a value"; ENV_FILE="$2"; shift 2 ;;
      --env=*) ENV_FILE="${1#*=}"; shift ;;
      -h|--help) usage; exit 0 ;;
      -*) usage_err "unknown option: $1" ;;
      *) usage_err "unexpected argument: $1" ;;
    esac
  done
  if [ "$DRY_RUN" = 1 ] && [ "$BUILD_ONLY" = 1 ]; then usage_err "--dry-run and --build-only cannot be combined"; fi
  if [ -n "$ROLLBACK" ] && [ "$SKIP_BUILD" != 1 ]; then SKIP_BUILD=1; fi
}

# Read KEY from a KEY=VALUE env file without executing it.
env_file_get() {
  local file="$1" key="$2" line value
  [ -f "$file" ] || return 0
  line="$(grep -E "^[[:space:]]*${key}[[:space:]]*=" "$file" 2>/dev/null | tail -n 1 || true)"
  [ -n "$line" ] || return 0
  value="${line#*=}"
  value="$(printf '%s' "$value" | sed -e 's/^[[:space:]]*//' -e 's/[[:space:]]*$//' -e 's/^"//' -e 's/"$//' -e "s/^'//" -e "s/'$//")"
  printf '%s' "$value"
}

expand_home() {
  case "$1" in
    "~") printf '%s' "$HOME" ;;
    "~/"*) printf '%s/%s' "$HOME" "${1#\~/}" ;;
    *) printf '%s' "$1" ;;
  esac
}

load_config() {
  local required_only="${1:-0}"
  if [ ! -f "$ENV_FILE" ]; then
    fail "deploy env file not found: $ENV_FILE (copy deploy/deploy.env.example to deploy/deploy.env and fill in DEPLOY_HOST / DEPLOY_USER / DEPLOY_SSH_KEY)"
  fi
  DEPLOY_HOST="$(env_file_get "$ENV_FILE" DEPLOY_HOST)"
  DEPLOY_USER="$(env_file_get "$ENV_FILE" DEPLOY_USER)"
  [ -n "$DEPLOY_HOST" ] || fail "DEPLOY_HOST is empty in $ENV_FILE"
  [ -n "$DEPLOY_USER" ] || fail "DEPLOY_USER is empty in $ENV_FILE"
  case "$DEPLOY_HOST" in *[!A-Za-z0-9._:-]*) fail "DEPLOY_HOST contains unsupported characters: $DEPLOY_HOST" ;; esac
  case "$DEPLOY_USER" in *[!A-Za-z0-9._-]*) fail "DEPLOY_USER contains unsupported characters: $DEPLOY_USER" ;; esac
  DEPLOY_PORT="$(env_file_get "$ENV_FILE" DEPLOY_PORT)"; DEPLOY_PORT="${DEPLOY_PORT:-22}"
  case "$DEPLOY_PORT" in ''|*[!0-9]*) fail "DEPLOY_PORT must be a number: $DEPLOY_PORT" ;; esac
  DEPLOY_SSH_KEY="$(expand_home "$(env_file_get "$ENV_FILE" DEPLOY_SSH_KEY)")"
  DEPLOY_REMOTE_STAGING="$(env_file_get "$ENV_FILE" DEPLOY_REMOTE_STAGING)"; DEPLOY_REMOTE_STAGING="${DEPLOY_REMOTE_STAGING:-/tmp/qingxiu-deploy}"
  case "$DEPLOY_REMOTE_STAGING" in *[!A-Za-z0-9._/-]*) fail "DEPLOY_REMOTE_STAGING must contain only letters, digits and / . _ -: $DEPLOY_REMOTE_STAGING" ;; esac
  DEPLOY_USE_SUDO="$(env_file_get "$ENV_FILE" DEPLOY_USE_SUDO)"; DEPLOY_USE_SUDO="${DEPLOY_USE_SUDO:-1}"
  DEPLOY_SSH_STRICT_HOST_KEY_CHECKING="$(env_file_get "$ENV_FILE" DEPLOY_SSH_STRICT_HOST_KEY_CHECKING)"; DEPLOY_SSH_STRICT_HOST_KEY_CHECKING="${DEPLOY_SSH_STRICT_HOST_KEY_CHECKING:-accept-new}"
  QINGXIU_LOCAL_KEEP="$(env_file_get "$ENV_FILE" QINGXIU_LOCAL_KEEP)"; QINGXIU_LOCAL_KEEP="${QINGXIU_LOCAL_KEEP:-5}"
  DEPLOY_KEEP_STAGING="$(env_file_get "$ENV_FILE" DEPLOY_KEEP_STAGING)"; DEPLOY_KEEP_STAGING="${DEPLOY_KEEP_STAGING:-0}"
  DEPLOY_TARGET="${DEPLOY_USER}@${DEPLOY_HOST}"

  SSH_ARGS=(-p "$DEPLOY_PORT" -o BatchMode=yes -o ConnectTimeout=15 -o "StrictHostKeyChecking=$DEPLOY_SSH_STRICT_HOST_KEY_CHECKING")
  SCP_ARGS=(-P "$DEPLOY_PORT" -o BatchMode=yes -o ConnectTimeout=15 -o "StrictHostKeyChecking=$DEPLOY_SSH_STRICT_HOST_KEY_CHECKING")
  if [ -n "$DEPLOY_SSH_KEY" ]; then
    [ -f "$DEPLOY_SSH_KEY" ] || fail "DEPLOY_SSH_KEY file not found: $DEPLOY_SSH_KEY"
    SSH_ARGS+=(-i "$DEPLOY_SSH_KEY" -o IdentitiesOnly=yes)
    SCP_ARGS+=(-i "$DEPLOY_SSH_KEY" -o IdentitiesOnly=yes)
  fi
  if [ "$required_only" != 1 ]; then
    for tool in ssh scp; do command -v "$tool" >/dev/null 2>&1 || fail "required command not found: $tool (install the OpenSSH client)"; done
  fi
}

# --------------------------------------------------------------- building ----
find_python() {
  local c
  for c in python3 python; do
    if command -v "$c" >/dev/null 2>&1; then printf '%s' "$c"; return 0; fi
  done
  return 1
}

sha256_file() {
  local file="$1"
  if command -v sha256sum >/dev/null 2>&1; then sha256sum "$file" | awk '{print $1}'
  elif command -v shasum >/dev/null 2>&1; then shasum -a 256 "$file" | awk '{print $1}'
  elif command -v openssl >/dev/null 2>&1; then openssl dgst -sha256 "$file" | awk '{print $NF}'
  elif command -v python3 >/dev/null 2>&1; then python3 -c 'import hashlib,sys; print(hashlib.sha256(open(sys.argv[1],"rb").read()).hexdigest())' "$file"
  elif command -v python >/dev/null 2>&1; then python -c 'import hashlib,sys; print(hashlib.sha256(open(sys.argv[1],"rb").read()).hexdigest())' "$file"
  else echo "NO_SHA256_TOOL"; fi
}

git_revision() {
  if command -v git >/dev/null 2>&1; then
    ( cd "$ROOT" && git rev-parse --short HEAD 2>/dev/null | tr -d '\r' ) || true
  fi
}

prune_local_releases() {
  local dir="$1" keep="$2" n=0 f
  case "$keep" in ''|*[!0-9]*) keep=5 ;; esac
  [ "$keep" -ge 1 ] || keep=1
  while IFS= read -r f; do
    [ -n "$f" ] || continue
    n=$((n + 1))
    if [ "$n" -gt "$keep" ]; then
      rm -f "$f" "$f.sha256" && log "Pruned old local release: $(basename "$f")"
    fi
  done < <(ls -1t "$dir"/qingxiu-*.tar.gz 2>/dev/null | grep -E '/qingxiu-[0-9]{8}-[0-9]{6}(-[0-9a-f]+)?\.tar\.gz$')
}

build_release() {
  local py jar_bin rev ts local_base releases_dir build_dir war_stage war_file f sum
  py="$(find_python)" || fail "Python 3 not found (needed to run scripts/bootstrap.py)"
  for tool in java javac; do command -v "$tool" >/dev/null 2>&1 || fail "$tool not found; install JDK 17+"; done
  command -v jar >/dev/null 2>&1 || fail "jar not found; install a full JDK 17+ (used to package app/qingxiu.war)"
  command -v tar >/dev/null 2>&1 || fail "tar not found (needed to create the deployment package)"
  jar_bin="$(command -v jar)"
  rev="$(git_revision)"
  ts="$(date -u +%Y%m%d-%H%M%S)"
  RELEASE_ID="qingxiu-${ts}${rev:+-$rev}"
  local_base="$ROOT/.runtime/deploy"
  releases_dir="$local_base/releases"
  build_dir="$local_base/build/$RELEASE_ID"
  mkdir -p "$releases_dir" || fail "cannot create $releases_dir"
  rm -rf "$build_dir"
  mkdir -p "$build_dir/app" "$build_dir/ai-service/src" "$build_dir/database" "$build_dir/deploy" "$build_dir/runtime/lib" "$build_dir/config" || fail "cannot create build directory $build_dir"

  step "Building WAR ($RELEASE_ID)"
  log "1/4 Compiling Java: $py -S scripts/bootstrap.py"
  ( cd "$ROOT" && "$py" -S scripts/bootstrap.py ) || fail "bootstrap/compile failed; no package was created"
  [ -d "$ROOT/target/classes" ] || fail "target/classes missing after bootstrap"
  [ -f "$ROOT/src/main/webapp/WEB-INF/web.xml" ] || fail "src/main/webapp/WEB-INF/web.xml missing"
  [ -d "$ROOT/.tools/lib" ] || fail ".tools/lib missing after bootstrap"

  log "2/4 Staging webapp + WEB-INF/classes + WEB-INF/lib"
  war_stage="$build_dir/war"
  mkdir -p "$war_stage/WEB-INF/classes" "$war_stage/WEB-INF/lib" || fail "cannot stage WAR"
  cp -a "$ROOT/src/main/webapp/." "$war_stage/" || fail "cannot copy webapp sources"
  cp -a "$ROOT/target/classes/." "$war_stage/WEB-INF/classes/" || fail "cannot copy compiled classes"
  for f in "$ROOT"/.tools/lib/*.jar; do
    [ -f "$f" ] || fail "no dependency jars found in .tools/lib"
    case "$(basename "$f")" in
      tomcat-embed-*.jar|ecj-*.jar|jakarta.annotation-api-*.jar)
        # Provided by the external Tomcat container; mirror pom.xml's
        # packagingExcludes so the WAR never carries a second Servlet/JSP runtime.
        continue
        ;;
    esac
    cp "$f" "$war_stage/WEB-INF/lib/" || fail "cannot copy dependency jar $f"
  done
  war_file="$build_dir/app/qingxiu.war"
  ( cd "$war_stage" && "$jar_bin" cf "$war_file" . ) || fail "jar failed to create $war_file"
  [ -s "$war_file" ] || fail "WAR was not created"
  rm -rf "$war_stage"

  log "3/4 Packaging AI entry, SQL migrations and remote scripts"
  cp "$ROOT/ai-service/src/server.mjs" "$build_dir/ai-service/src/server.mjs" || fail "cannot copy ai-service/src/server.mjs"
  cp "$ROOT/ai-service/package.json" "$build_dir/ai-service/package.json" || fail "cannot copy ai-service/package.json"
  [ -f "$ROOT/ai-service/package-lock.json" ] && cp "$ROOT/ai-service/package-lock.json" "$build_dir/ai-service/package-lock.json"
  for f in "$ROOT"/database/*.sql; do cp "$f" "$build_dir/database/" || fail "cannot copy $f"; done
  cp "$ROOT/database/migrate.sh" "$build_dir/database/migrate.sh" || fail "cannot copy database/migrate.sh"
  cp "$ROOT/database/migrate.ps1" "$build_dir/database/migrate.ps1" || fail "cannot copy database/migrate.ps1"
  cp "$ROOT/deploy/remote-install.sh" "$build_dir/deploy/remote-install.sh" || fail "cannot copy remote-install.sh"
  cp "$ROOT/deploy/remote-rollback.sh" "$build_dir/deploy/remote-rollback.sh" || fail "cannot copy remote-rollback.sh"
  cp "$ROOT/deploy/install.sh" "$build_dir/install.sh" || fail "cannot copy install.sh"
  cp "$ROOT/deploy/package-README.md" "$build_dir/README.md" || fail "cannot copy package README"
  mkdir -p "$build_dir/deploy/env" "$build_dir/deploy/systemd" "$build_dir/deploy/nginx" || fail "cannot create deploy template directories"
  cp "$ROOT"/deploy/env/*.example "$build_dir/deploy/env/" || fail "cannot copy env templates"
  cp "$ROOT"/deploy/systemd/*.service "$build_dir/deploy/systemd/" || fail "cannot copy systemd templates"
  cp "$ROOT"/deploy/nginx/*.example "$build_dir/deploy/nginx/" || fail "cannot copy nginx template"
  cp "$ROOT/deploy/local/start.ps1" "$build_dir/start.ps1" || fail "cannot copy start.ps1"
  cp "$ROOT/deploy/local/start.sh" "$build_dir/start.sh" || fail "cannot copy start.sh"
  for f in stop.ps1 status.ps1 stop.sh status.sh; do
    cp "$ROOT/$f" "$build_dir/$f" || fail "cannot copy $f"
  done
  for f in start.ps1 start.sh stop.ps1; do
    cp "$ROOT/ai-service/$f" "$build_dir/ai-service/$f" || fail "cannot copy ai-service/$f"
  done
  cp "$ROOT/config/local.properties.example" "$build_dir/config/local.properties.example" || fail "cannot copy config/local.properties.example"
  for f in "$ROOT"/.tools/lib/*.jar; do
    [ -f "$f" ] || continue
    case "$(basename "$f")" in
      tomcat-embed-*|ecj-*|jakarta.annotation-api-*) cp "$f" "$build_dir/runtime/lib/" || fail "cannot copy runtime jar $f" ;;
    esac
  done
  chmod 755 "$build_dir/database/migrate.sh" "$build_dir/install.sh" "$build_dir/start.sh" "$build_dir/stop.sh" "$build_dir/status.sh" "$build_dir/ai-service/start.sh" "$build_dir/deploy/remote-install.sh" "$build_dir/deploy/remote-rollback.sh" 2>/dev/null || true

  {
    printf 'release=%s\n' "$RELEASE_ID"
    printf 'built_at=%s\n' "$(date -u +%Y-%m-%dT%H:%M:%SZ)"
    printf 'git_commit=%s\n' "${rev:-unknown}"
  } > "$build_dir/VERSION"
  ( cd "$build_dir" && {
      printf '%s  %s\n' "$(sha256_file app/qingxiu.war)" "app/qingxiu.war"
      printf '%s  %s\n' "$(sha256_file ai-service/src/server.mjs)" "ai-service/src/server.mjs"
      printf '%s  %s\n' "$(sha256_file database/migrate.sh)" "database/migrate.sh"
      printf '%s  %s\n' "$(sha256_file database/migrate.ps1)" "database/migrate.ps1"
      printf '%s  %s\n' "$(sha256_file install.sh)" "install.sh"
      printf '%s  %s\n' "$(sha256_file start.sh)" "start.sh"
      printf '%s  %s\n' "$(sha256_file start.ps1)" "start.ps1"
      printf '%s  %s\n' "$(sha256_file stop.sh)" "stop.sh"
      printf '%s  %s\n' "$(sha256_file stop.ps1)" "stop.ps1"
    } > SHA256SUMS ) || fail "cannot write SHA256SUMS"
  [ -s "$build_dir/SHA256SUMS" ] || fail "SHA256SUMS is empty"

  log "4/4 Creating release tarball"
  PACKAGE="$releases_dir/$RELEASE_ID.tar.gz"
  tar -czf "$PACKAGE" -C "$build_dir" . || fail "tar failed to create $PACKAGE"
  sum="$(sha256_file "$PACKAGE")"
  printf '%s  %s\n' "$sum" "$(basename "$PACKAGE")" > "$PACKAGE.sha256"
  rm -rf "$build_dir"
  prune_local_releases "$releases_dir" "$QINGXIU_LOCAL_KEEP"
  log "Release package: $PACKAGE"
  log "WAR:             app/qingxiu.war inside package ($(wc -c < "$PACKAGE" | tr -d ' ') bytes archive)"
  log "SHA-256:         $sum"
}

select_package() {
  local releases_dir="$ROOT/.runtime/deploy/releases" base
  if [ -n "$PACKAGE" ]; then
    [ -f "$PACKAGE" ] || fail "package not found: $PACKAGE"
    base="$(basename "$PACKAGE")"
    case "$base" in
      *.tar.gz) RELEASE_ID="${base%.tar.gz}" ;;
      *) RELEASE_ID="release-$(date -u +%Y%m%d-%H%M%S)" ;;
    esac
    return 0
  fi
  PACKAGE="$(ls -1t "$releases_dir"/qingxiu-*.tar.gz 2>/dev/null | head -n 1 || true)"
  [ -n "$PACKAGE" ] && [ -f "$PACKAGE" ] || fail "--skip-build requested but no local release found under .runtime/deploy/releases (run without --skip-build first)"
  base="$(basename "$PACKAGE")"
  RELEASE_ID="${base%.tar.gz}"
}

# ------------------------------------------------------------- remote env ----
sh_quote() {
  local s="$1" out="" ch i=0 len=${#1}
  while [ "$i" -lt "$len" ]; do
    ch="${s:$i:1}"
    if [ "$ch" = "'" ]; then out="$out'\\''"; else out="$out$ch"; fi
    i=$((i + 1))
  done
  printf "'%s'" "$out"
}

write_remote_env() {
  local out="$1" keys key val
  mkdir -p "$(dirname "$out")" || fail "cannot create temp directory"
  : > "$out" || fail "cannot write temporary env file"
  chmod 600 "$out" 2>/dev/null || true
  {
    printf '# Generated by deploy.sh from %s; deleted after upload.\n' "$(basename "$ENV_FILE")"
    printf 'QINGXIU_DEPLOY_RELEASE=%s\n' "$(sh_quote "$RELEASE_ID")"
  } >> "$out"
  keys="$(grep -E '^[[:space:]]*[A-Za-z_][A-Za-z0-9_]*[[:space:]]*=' "$ENV_FILE" 2>/dev/null | sed -e 's/^[[:space:]]*//' -e 's/[[:space:]]*=.*//' | sort -u || true)"
  for key in $keys; do
    case "$key" in
      QINGXIU_LOCAL_KEEP|QINGXIU_DEPLOY_RELEASE|QINGXIU_DEPLOY_ENV) continue ;;
      QINGXIU_*) ;;
      *) continue ;;
    esac
    val="$(env_file_get "$ENV_FILE" "$key")"
    printf '%s=%s\n' "$key" "$(sh_quote "$val")" >> "$out"
  done
}

print_remote_key_summary() {
  local keys key list=""
  keys="$(grep -E '^[[:space:]]*[A-Za-z_][A-Za-z0-9_]*[[:space:]]*=' "$ENV_FILE" 2>/dev/null | sed -e 's/^[[:space:]]*//' -e 's/[[:space:]]*=.*//' | sort -u || true)"
  for key in $keys; do
    case "$key" in
      QINGXIU_LOCAL_KEEP|QINGXIU_DEPLOY_ENV) continue ;;
      QINGXIU_*) list="$list $key" ;;
    esac
  done
  printf '%s' "${list# }"
}

ssh_run() { ssh "${SSH_ARGS[@]}" "$DEPLOY_TARGET" "$1"; }
scp_put() { scp "${SCP_ARGS[@]}" "$1" "$DEPLOY_TARGET:$2"; }

remote_cleanup_env() { # stage_remote
  ssh_run "rm -f $(sh_quote "$1/remote.env")" >/dev/null 2>&1 || true
}

# --------------------------------------------------------------- commands ----
do_build_only() {
  if [ "$SKIP_BUILD" = 1 ]; then select_package; else build_release; fi
  printf '%s\n' "$PACKAGE"
  exit 0
}

dry_run_deploy() {
  load_config 1
  local db_note="disabled (--skip-db)" db_user
  if [ "$SKIP_DB" != 1 ]; then
    db_user="$(env_file_get "$ENV_FILE" QINGXIU_DB_USER)"
    if [ -n "$db_user" ]; then
      db_note="enabled (QINGXIU_DB_USER=$db_user, QINGXIU_DB_NAME=$(env_file_get "$ENV_FILE" QINGXIU_DB_NAME))"
    else
      db_note="enabled; no QINGXIU_DB_USER in deploy.env (server /etc/qingxiu/db-migrate.env will be used, otherwise pass --skip-db)"
    fi
  fi
  step "Dry run: no build, upload or remote change will be performed"
  if [ -n "$ROLLBACK" ]; then
    log "Mode     : rollback files only (database is never restored automatically)"
    log "Rollback : $ROLLBACK"
    log "Target   : ${DEPLOY_TARGET}:${DEPLOY_PORT}"
    log "Staging  : ${DEPLOY_REMOTE_STAGING}/rollback-<timestamp>"
    log "Steps    : upload remote-rollback.sh + env -> sudo bash remote-rollback.sh --backup <resolved> --env remote.env"
    log "Remote env keys (values hidden): $(print_remote_key_summary)"
    log "Dry run complete. No files, packages or remote state were changed."
    return 0
  fi
  if [ "$SKIP_BUILD" = 1 ]; then
    if [ -n "$PACKAGE" ]; then
      log "Package  : $PACKAGE (--package; not built in dry-run)"
    else
      log "Package  : latest local release under .runtime/deploy/releases (if any)"
    fi
  else
    log "Package  : will be built into .runtime/deploy/releases/qingxiu-<timestamp>-<sha>.tar.gz"
    log "Build    : python -S scripts/bootstrap.py -> WAR (src/main/webapp + target/classes + .tools/lib/*.jar)"
    log "           -> package WAR + ai-service entry + database/*.sql + deploy scripts"
  fi
  log "Target   : ${DEPLOY_TARGET}:${DEPLOY_PORT} (key: ${DEPLOY_SSH_KEY:-ssh-agent/default})"
  log "Staging  : ${DEPLOY_REMOTE_STAGING}/<release>"
  log "DB step  : $db_note"
  if [ "$SKIP_AI" = 1 ]; then log "AI step  : skipped (--skip-ai)"; else log "AI step  : install ai-service/src/server.mjs and restart the AI service"; fi
  if [ "$SKIP_SYNC" = 1 ]; then log "Sync     : skipped (--skip-sync)"; else log "Sync     : QINGXIU_SYNC_ASSETS_CMD if configured, otherwise skipped"; fi
  log "Remote command: sudo -n bash remote-install.sh --package <pkg> --env remote.env$( [ "$SKIP_DB" = 1 ] && printf ' --skip-db' )$( [ "$SKIP_AI" = 1 ] && printf ' --skip-ai' )$( [ "$SKIP_SYNC" = 1 ] && printf ' --skip-sync' )"
  log "Remote env keys (values hidden): $(print_remote_key_summary)"
  log "Dry run complete. No files, packages or remote state were changed."
  exit 0
}

do_rollback() {
  local target_path stage_remote rc cmd
  if [ -n "${QINGXIU_DEPLOY_ENV_FROM_CLI:-}" ] && [ ! -f "$ENV_FILE" ]; then :; fi
  load_config
  case "$ROLLBACK" in
    /*) target_path="$ROLLBACK" ;;
    pre-*) target_path="$(env_file_get "$ENV_FILE" QINGXIU_BACKUP_DIR)"; target_path="${target_path:-/opt/qingxiu/backups}/$ROLLBACK" ;;
    *) fail "--rollback expects a backup directory path (e.g. /opt/qingxiu/backups/pre-20261220-051500) or a pre-<timestamp> name" ;;
  esac
  command -v tar >/dev/null 2>&1 || true
  TMP_DIR="$(mktemp -d "${TMPDIR:-/tmp}/qingxiu-deploy.XXXXXX")" || fail "cannot create temp directory"
  REMOTE_ENV_LOCAL="$TMP_DIR/remote.env"
  write_remote_env "$REMOTE_ENV_LOCAL"
  stage_remote="${DEPLOY_REMOTE_STAGING}/rollback-$(date -u +%Y%m%d-%H%M%S)"
  step "Rolling back files on ${DEPLOY_TARGET}"
  log "Backup: $target_path"
  ssh_run "mkdir -p $(sh_quote "$stage_remote")" || fail "cannot create remote staging directory $stage_remote"
  scp_put "$ROOT/deploy/remote-rollback.sh" "$stage_remote/remote-rollback.sh" || fail "upload of remote-rollback.sh failed"
  scp_put "$REMOTE_ENV_LOCAL" "$stage_remote/remote.env" || fail "upload of remote env failed"
  cmd="cd $(sh_quote "$stage_remote") && chmod 600 remote.env && "
  if [ "$DEPLOY_USE_SUDO" = 1 ]; then cmd="${cmd}sudo -n bash remote-rollback.sh"; else cmd="${cmd}bash remote-rollback.sh"; fi
  cmd="${cmd} --backup $(sh_quote "$target_path") --env remote.env"
  [ "$SKIP_AI" = 1 ] && cmd="$cmd --skip-ai"
  [ "$SKIP_SYNC" = 1 ] && cmd="$cmd --skip-sync"
  ssh_run "$cmd"
  rc=$?
  remote_cleanup_env "$stage_remote"
  if [ "$rc" = 0 ] && [ "$DEPLOY_KEEP_STAGING" != 1 ]; then ssh_run "rm -rf $(sh_quote "$stage_remote")" >/dev/null 2>&1 || true; else warn "Remote staging kept for review: $stage_remote"; fi
  if [ "$rc" != 0 ]; then fail "remote rollback failed (exit $rc)"; fi
  log "Rollback finished successfully."
  exit 0
}

do_deploy() {
  local stage_remote pkg_base remote_cmd rc keys_summary
  load_config
  if [ "$SKIP_BUILD" = 1 ]; then select_package; else build_release; fi
  [ -f "$PACKAGE" ] || fail "package missing: $PACKAGE"
  pkg_base="$(basename "$PACKAGE")"
  stage_remote="${DEPLOY_REMOTE_STAGING}/${RELEASE_ID}"
  TMP_DIR="$(mktemp -d "${TMPDIR:-/tmp}/qingxiu-deploy.XXXXXX")" || fail "cannot create temp directory"
  REMOTE_ENV_LOCAL="$TMP_DIR/remote.env"
  write_remote_env "$REMOTE_ENV_LOCAL"

  step "Uploading $RELEASE_ID to ${DEPLOY_TARGET}"
  log "Package: $PACKAGE"
  ssh_run "mkdir -p $(sh_quote "$stage_remote")" || fail "cannot create remote staging directory $stage_remote (check SSH access and DEPLOY_REMOTE_STAGING)"
  scp_put "$PACKAGE" "$stage_remote/$pkg_base" || fail "upload of package failed"
  scp_put "$ROOT/deploy/remote-install.sh" "$stage_remote/remote-install.sh" || fail "upload of remote-install.sh failed"
  scp_put "$REMOTE_ENV_LOCAL" "$stage_remote/remote.env" || fail "upload of remote env failed"
  log "Uploaded package + remote scripts (remote env mode 600 after chmod)."

  remote_cmd="cd $(sh_quote "$stage_remote") && chmod 600 remote.env && "
  if [ "$DEPLOY_USE_SUDO" = 1 ]; then remote_cmd="${remote_cmd}sudo -n bash remote-install.sh"; else remote_cmd="${remote_cmd}bash remote-install.sh"; fi
  remote_cmd="${remote_cmd} --package $(sh_quote "$pkg_base") --env remote.env"
  [ "$SKIP_DB" = 1 ] && remote_cmd="$remote_cmd --skip-db"
  [ "$SKIP_AI" = 1 ] && remote_cmd="$remote_cmd --skip-ai"
  [ "$SKIP_SYNC" = 1 ] && remote_cmd="$remote_cmd --skip-sync"

  step "Running remote install"
  ssh_run "$remote_cmd"
  rc=$?
  remote_cleanup_env "$stage_remote"
  if [ "$rc" = 0 ] && [ "$DEPLOY_KEEP_STAGING" != 1 ]; then
    ssh_run "rm -rf $(sh_quote "$stage_remote")" >/dev/null 2>&1 || true
  else
    warn "Remote staging kept for review: ${DEPLOY_TARGET}:${stage_remote}"
  fi
  if [ "$rc" != 0 ]; then fail "remote install failed (exit $rc); see output above, backups remain under the server backup directory"; fi
  step "Deploy finished"
  log "Release: $RELEASE_ID"
  log "Target : ${DEPLOY_TARGET}"
  log "Next   : verify the public URL and check server logs/backups if anything looks wrong."
  exit 0
}

main() {
  parse_args "$@"
  if [ "$BUILD_ONLY" = 1 ]; then do_build_only; fi
  if [ "$DRY_RUN" = 1 ]; then dry_run_deploy; fi
  if [ -n "$ROLLBACK" ]; then do_rollback; fi
  do_deploy
}

main "$@"
