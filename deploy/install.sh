#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"

if [ "$(id -u)" != 0 ]; then
  echo "请使用 root 运行：sudo bash install.sh" >&2
  exit 1
fi

TMP_DIR="$(mktemp -d "${TMPDIR:-/tmp}/qingxiu-release.XXXXXX")"
cleanup() { rm -rf "$TMP_DIR"; }
trap cleanup EXIT

# remote-install.sh expects a tarball. Rebuild the same layout from the
# extracted release directory so this script can be run after extraction.
PKG="$TMP_DIR/package.tar.gz"
tar -czf "$PKG" -C "$ROOT" .

DRY=0
for arg in "$@"; do
  [ "$arg" = "--dry-run" ] && DRY=1
done

if [ "$DRY" = 0 ]; then
  bash "$ROOT/deploy/remote-install.sh" --package "$PKG" "$@" --dry-run
fi
bash "$ROOT/deploy/remote-install.sh" --package "$PKG" "$@"
