#!/usr/bin/env bash
# Qingxiu DNA remote file rollback (runs on the Linux server as root, normally invoked by
# deploy/deploy.sh --rollback <backup> or deploy/deploy.ps1 -Rollback <backup>).
#
# Restores the WAR and AI server.mjs from a backup directory created by remote-install.sh
# (pre-<timestamp>/), removes the unpacked WAR directory, restarts the services, re-runs
# the configured static asset sync and verifies health. It does NOT restore the database:
# the database dump path is printed (from MANIFEST) for an explicit manual restore.
#
# Usage:
#   sudo bash remote-rollback.sh --backup /opt/qingxiu/backups/pre-20261220-051500 \
#        [--env /tmp/qingxiu-deploy/rollback.env] [--skip-ai] [--skip-sync]
#        [--dry-run] [--no-restart] [--allow-non-root] [--help]

set -u
LC_ALL=C

DRY_RUN=0
NO_RESTART=0
SKIP_AI=0
SKIP_SYNC=0
ALLOW_NON_ROOT=0
BACKUP=""
ENV_FILE=""

log()  { printf '%s\n' "$*"; }
step() { printf '\n== %s ==\n' "$*"; }
note() { printf '[NOTE] %s\n' "$*"; }
warn() { printf '[WARN] %s\n' "$*" >&2; }
fail() { printf '[ERROR] %s\n' "$*" >&2; exit 1; }

usage() {
  cat <<'USAGE'
Usage: remote-rollback.sh --backup DIR [options]

  --backup DIR      Backup directory created by remote-install.sh (pre-<timestamp>).
  --env FILE        Shell-compatible KEY=VALUE config file (same layout as remote-install).
  --skip-ai         Do not restore/restart the AI server.mjs.
  --skip-sync       Do not run QINGXIU_SYNC_ASSETS_CMD.
  --dry-run         Print the plan; make no changes.
  --no-restart      Restore files only; do not restart services or verify health.
  --allow-non-root  Testing only: skip the root requirement.
  -h, --help        Show this help.

This restores FILES only. Database migrations are never rolled back automatically; if the
backup contains a dump, restore it manually during a maintenance window (see MANIFEST).
USAGE
}

parse_args() {
  while [ "$#" -gt 0 ]; do
    case "$1" in
      --backup) [ "$#" -ge 2 ] || fail "--backup requires a value"; BACKUP="$2"; shift 2 ;;
      --backup=*) BACKUP="${1#*=}"; shift ;;
      --env) [ "$#" -ge 2 ] || fail "--env requires a value"; ENV_FILE="$2"; shift 2 ;;
      --env=*) ENV_FILE="${1#*=}"; shift ;;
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
  set -a
  # shellcheck disable=SC1090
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
  QINGXIU_HEALTH_URL="${QINGXIU_HEALTH_URL:-http://127.0.0.1:8080/api/health}"
  QINGXIU_AI_HEALTH_URL="${QINGXIU_AI_HEALTH_URL:-http://127.0.0.1:8787/health}"
  QINGXIU_SYSTEMCTL="${QINGXIU_SYSTEMCTL:-systemctl}"
  # Static assets are bundled in the WAR; an extra sync command is optional and only for an
  # operator-owned local static directory. Default: none.
  QINGXIU_SYNC_ASSETS_CMD="${QINGXIU_SYNC_ASSETS_CMD-}"
}

install_file() {
  local src="$1" dest="$2" mode="$3" tmp="${2}.rollback.$$"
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

http_get() { curl -fsS --max-time 3 "$1" 2>/dev/null; }

wait_health() {
  local url="$1" label="$2" timeout="${3:-60}" i=0 body
  while [ "$i" -lt "$timeout" ]; do
    if body="$(http_get "$url")"; then
      case "$body" in
        *'"storage":"MYSQL_UNAVAILABLE"'*) : ;;
        *) log "Health OK: $label ($url)"; return 0 ;;
      esac
    fi
    sleep 1
    i=$((i + 1))
  done
  printf '[ERROR] Health check failed for %s: %s\n' "$label" "$url" >&2
  return 1
}

main() {
  parse_args "$@"
  load_env_file "$ENV_FILE"
  set_defaults

  [ -n "$BACKUP" ] || fail "--backup is required (try --help)"
  [ -d "$BACKUP" ] || fail "backup directory not found: $BACKUP"
  if [ "$(id -u)" != 0 ] && [ "$DRY_RUN" != 1 ] && [ "$ALLOW_NON_ROOT" != 1 ]; then
    fail "remote-rollback must run as root (use sudo -n, or pass --dry-run to preview)"
  fi
  for tool in curl; do command -v "$tool" >/dev/null 2>&1 || fail "required command not found: $tool"; done
  if [ "$NO_RESTART" != 1 ] && [ -n "$QINGXIU_SERVICE" ]; then
    command -v "$QINGXIU_SYSTEMCTL" >/dev/null 2>&1 || fail "systemctl not found ($QINGXIU_SYSTEMCTL)"
  fi
  if [ ! -f "$BACKUP/ROOT.war" ] && [ "$SKIP_AI" != 1 ] && [ ! -f "$BACKUP/server.mjs" ]; then
    fail "backup contains neither ROOT.war nor server.mjs: $BACKUP"
  fi
  if [ "$(id -u)" = 0 ] && ! id "$QINGXIU_APP_USER" >/dev/null 2>&1; then
    fail "system user '$QINGXIU_APP_USER' does not exist (set QINGXIU_APP_USER)"
  fi

  step "Rolling back files from $BACKUP"
  if [ -f "$BACKUP/ROOT.war" ]; then
    install_file "$BACKUP/ROOT.war" "$QINGXIU_WAR_PATH" 644 || fail "cannot restore WAR"
    if [ "$DRY_RUN" = 1 ]; then
      printf '[DRY-RUN] rm -rf %s\n' "$QINGXIU_WAR_UNPACK_DIR"
    else
      rm -rf "$QINGXIU_WAR_UNPACK_DIR"
      log "Restored WAR -> $QINGXIU_WAR_PATH"
    fi
  else
    warn "Backup has no ROOT.war; WAR left unchanged."
  fi
  if [ "$SKIP_AI" != 1 ]; then
    if [ -f "$BACKUP/server.mjs" ]; then
      install_file "$BACKUP/server.mjs" "$QINGXIU_AI_DIR/src/server.mjs" 644 || fail "cannot restore AI server.mjs"
      log "Restored AI server.mjs -> $QINGXIU_AI_DIR/src/server.mjs"
    else
      note "Backup has no server.mjs; AI entry point left unchanged."
    fi
  fi

  if [ "$NO_RESTART" = 1 ]; then
    note "--no-restart: services were not restarted."
  elif [ "$DRY_RUN" = 1 ]; then
    printf '[DRY-RUN] %s restart %s\n' "$QINGXIU_SYSTEMCTL" "$QINGXIU_SERVICE"
    printf '[DRY-RUN] wait for %s\n' "$QINGXIU_HEALTH_URL"
    if [ "$SKIP_AI" != 1 ] && [ -n "$QINGXIU_AI_SERVICE" ]; then
      printf '[DRY-RUN] %s restart %s\n' "$QINGXIU_SYSTEMCTL" "$QINGXIU_AI_SERVICE"
      printf '[DRY-RUN] wait for %s\n' "$QINGXIU_AI_HEALTH_URL"
    fi
    if [ "$SKIP_SYNC" != 1 ] && [ -n "$QINGXIU_SYNC_ASSETS_CMD" ]; then printf '[DRY-RUN] sync assets: %s\n' "$QINGXIU_SYNC_ASSETS_CMD"; fi
  else
    "$QINGXIU_SYSTEMCTL" restart "$QINGXIU_SERVICE" || fail "failed to restart $QINGXIU_SERVICE"
    wait_health "$QINGXIU_HEALTH_URL" "Java (rolled back)" 60 || fail "Java health check failed after rollback; inspect services manually"
    if [ "$SKIP_SYNC" != 1 ] && [ -n "$QINGXIU_SYNC_ASSETS_CMD" ]; then
      log "Syncing static assets: $QINGXIU_SYNC_ASSETS_CMD"
      sh -c "$QINGXIU_SYNC_ASSETS_CMD" || fail "static asset sync failed after rollback"
    fi
    if [ "$SKIP_AI" != 1 ] && [ -n "$QINGXIU_AI_SERVICE" ]; then
      "$QINGXIU_SYSTEMCTL" restart "$QINGXIU_AI_SERVICE" || fail "failed to restart $QINGXIU_AI_SERVICE"
      if [ -n "$QINGXIU_AI_HEALTH_URL" ]; then
        wait_health "$QINGXIU_AI_HEALTH_URL" "AI (rolled back)" 30 || fail "AI health check failed after rollback"
      fi
    fi
  fi

  step "Rollback complete"
  log "Files restored from: $BACKUP"
  if [ -f "$BACKUP/MANIFEST" ]; then
    local dump
    dump="$(sed -n 's/^db_dump=//p' "$BACKUP/MANIFEST" | head -n 1)"
    if [ -n "$dump" ] && [ "$dump" != "none" ]; then
      log "Database dump (NOT restored automatically): $dump"
      log "To restore manually (maintenance window): gunzip -c '$dump' | mysql -u <admin> -p <db>  (or: mysql -u <admin> -p <db> < '$dump')"
    fi
  fi
  log "Database migrations are not rolled back by this script."
}

trap 'exit 130' INT
trap 'exit 143' TERM
main "$@"
