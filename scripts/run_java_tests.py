"""Compile and run the project's repeatable Java contract tests (no Maven/JUnit required).

Pure tests always run. Database tests only run with --with-db and a DB_URL environment
pointing at an isolated test database (see scripts/run_db_tests.ps1).
"""
from __future__ import annotations

import argparse
import os
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
LIB = ROOT / ".tools" / "lib"
CLASSES = ROOT / "target" / "classes"
TEST_CLASSES = ROOT / "target" / "test-classes"
SEP = os.pathsep

PURE_TESTS = [
    "cn.qingxiu.AssetProvenanceCheck",
    "cn.qingxiu.service.RecognitionHintContractTest",
    "cn.qingxiu.service.ClientIpPolicyTest",
    "cn.qingxiu.service.LoginAttemptGuardTest",
    "cn.qingxiu.service.BoundedExecutorTest",
    "cn.qingxiu.service.CatalogContractTest",
    "cn.qingxiu.service.RecognitionDiagnosticsTest",
    "cn.qingxiu.service.RecognitionSmokeTest",
]
DB_TESTS = [
    "cn.qingxiu.service.AuthConcurrencyDbTest",
    "cn.qingxiu.service.WorkIntegrityDbTest",
    "cn.qingxiu.service.WorkListQueryCountTest",
    "cn.qingxiu.service.SettingsRepositoryDbTest",
    "cn.qingxiu.service.CommunitySiteAiDbTest",
]


def run(command, **kwargs):
    print("+", " ".join(str(part) for part in command), flush=True)
    return subprocess.run(command, **kwargs)


def main(argv=None):
    parser = argparse.ArgumentParser()
    parser.add_argument("--no-compile", action="store_true", help="skip bootstrap.py (main classes already built)")
    parser.add_argument("--with-db", action="store_true", help="also run database integration tests")
    parser.add_argument("--only", default="", help="comma-separated simple class names to run")
    options = parser.parse_args(argv)

    if not options.no_compile:
        result = run([sys.executable, "-S", str(ROOT / "scripts" / "bootstrap.py")], cwd=ROOT)
        if result.returncode:
            return result.returncode

    TEST_CLASSES.mkdir(parents=True, exist_ok=True)
    test_sources = sorted(str(path) for path in (ROOT / "src" / "test" / "java").rglob("*.java"))
    classpath = SEP.join([str(CLASSES), str(LIB / "*")])
    result = run(["javac", "--release", "17", "-encoding", "UTF-8", "-cp", classpath,
                  "-d", str(TEST_CLASSES), *test_sources], cwd=ROOT)
    if result.returncode:
        return result.returncode

    run_classpath = SEP.join([str(CLASSES), str(TEST_CLASSES), str(LIB / "*")])
    tests = list(PURE_TESTS)
    if options.with_db:
        tests.extend(DB_TESTS)
    if options.only:
        wanted = {name.strip() for name in options.only.split(",") if name.strip()}
        known = {name.rsplit(".", 1)[-1] for name in tests}
        unknown = sorted(wanted - known)
        if unknown:
            print("Unknown test class(es): " + ", ".join(unknown), file=sys.stderr)
            return 2
        tests = [name for name in tests if name.rsplit(".", 1)[-1] in wanted]
        if not tests:
            print("No test class selected.", file=sys.stderr)
            return 2
    failures = []
    for name in tests:
        print(f"\n=== {name} ===", flush=True)
        result = run(["java", "-cp", run_classpath, name], cwd=ROOT)
        if result.returncode:
            failures.append(name)
    if failures:
        print("\nFAILED: " + ", ".join(failures), file=sys.stderr)
        return 1
    print(f"\nAll {len(tests)} Java test classes passed.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
