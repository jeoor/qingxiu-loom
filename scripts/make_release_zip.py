#!/usr/bin/env python3
"""Create a Windows-friendly ZIP of an extracted release build directory."""

from __future__ import annotations

import sys
import zipfile
from pathlib import Path


STORED_SUFFIXES = {".war", ".jar", ".png", ".jpg", ".jpeg", ".webp", ".woff", ".woff2"}


def main() -> int:
    if len(sys.argv) != 3:
        print("Usage: make_release_zip.py BUILD_DIR OUTPUT.zip", file=sys.stderr)
        return 2
    source = Path(sys.argv[1]).resolve()
    output = Path(sys.argv[2]).resolve()
    if not source.is_dir():
        print(f"Build directory not found: {source}", file=sys.stderr)
        return 1
    files = sorted(p for p in source.rglob("*") if p.is_file())
    if not files:
        print(f"Build directory is empty: {source}", file=sys.stderr)
        return 1
    tmp = output.with_name(output.name + ".part")
    tmp.unlink(missing_ok=True)
    try:
        with zipfile.ZipFile(tmp, "w", compression=zipfile.ZIP_DEFLATED, compresslevel=9) as archive:
            for path in files:
                arcname = path.relative_to(source).as_posix()
                kwargs = {"compress_type": zipfile.ZIP_STORED} if path.suffix.lower() in STORED_SUFFIXES else {}
                archive.write(path, arcname, **kwargs)
        tmp.replace(output)
    except Exception:
        tmp.unlink(missing_ok=True)
        raise
    print(f"ZIP release: {output} ({output.stat().st_size} bytes, {len(files)} files)")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
