#!/usr/bin/env python3
"""Read-only audit of the SCI-R3 adversarial scenario matrix.

Contract: 120 scenario rows (SCN-001..SCN-120), every row PASS with a bound
executed evidence record, an ancestor SHA, and a discoverable test symbol.
This is an audit of the recorded evidence, not a replacement for executing the
tests. Exit 0 only when every row satisfies the whole contract.
"""

from __future__ import annotations

import argparse
import json
import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
DOCS = ROOT / "docs/development/super-cross-integration"
MATRIX = DOCS / "SCI_R3_ADVERSARIAL_MATRIX.json"
EVIDENCE = DOCS / "SCI_R3_EVIDENCE.jsonl"
TEST_BASES = (
    "player/src/test", "player/src/androidTest", "app/src/test",
    "app/src/androidTest", "data/src/test", "michi-link-client/src/test",
)


def git(*args: str) -> tuple[int, str]:
    proc = subprocess.run(["git", *args], cwd=ROOT, text=True, capture_output=True)
    return proc.returncode, proc.stdout.strip()


def test_symbol_exists(name: str) -> bool:
    symbol = name.split(".")[-1].strip()
    if not symbol:
        return False
    for base in TEST_BASES:
        directory = ROOT / base
        if not directory.exists():
            continue
        for path in directory.rglob("*.kt"):
            try:
                if symbol in path.read_text(encoding="utf-8", errors="ignore"):
                    return True
            except OSError:
                continue
    return False


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--json", action="store_true", help="print the machine report")
    args = parser.parse_args()

    payload = json.loads(MATRIX.read_text(encoding="utf-8"))
    scenarios = payload.get("scenarios") or []
    evidence = {}
    for line in EVIDENCE.read_text(encoding="utf-8").splitlines():
        if line.strip():
            record = json.loads(line)
            evidence[record.get("id")] = record
    _, head = git("rev-parse", "HEAD")

    errors: list[str] = []
    expected = {f"SCN-{number:03d}" for number in range(1, 121)}
    actual = {row.get("id") for row in scenarios}
    if payload.get("minimum") != 120 or len(scenarios) != 120:
        errors.append(f"denominator {len(scenarios)}/{payload.get('minimum')}")
    if actual != expected:
        errors.append(f"identity mismatch: {sorted(expected ^ actual)[:5]}")

    for row in scenarios:
        rid = row.get("id", "<unknown>")
        if row.get("status") != "PASS" or row.get("result") != "PASS":
            errors.append(f"{rid}: status={row.get('status')!r} result={row.get('result')!r}")
            continue
        test = row.get("test") or ""
        sha = row.get("sha") or ""
        if not test:
            errors.append(f"{rid}: PASS without test")
            continue
        if not re.fullmatch(r"[0-9a-f]{40}", sha):
            errors.append(f"{rid}: invalid sha")
            continue
        code, _ = git("merge-base", "--is-ancestor", sha, head)
        if code != 0:
            errors.append(f"{rid}: sha not an ancestor of HEAD")
        if not test_symbol_exists(test):
            errors.append(f"{rid}: test symbol not found: {test}")
        bound = evidence.get(row.get("evidence_id") or "")
        if bound is None:
            errors.append(f"{rid}: unbound evidence")
            continue
        if bound.get("result") != "PASS":
            errors.append(f"{rid}: bound evidence not PASS")
        if bound.get("sha") != sha:
            errors.append(f"{rid}: evidence sha differs")
        if test not in (bound.get("tests") or []):
            errors.append(f"{rid}: test not listed by evidence")

    report = {
        "result": "PASS" if not errors else "FAIL",
        "head": head,
        "scenarios": len(scenarios),
        "passed": len([row for row in scenarios if row.get("status") == "PASS"]),
        "evidence_records": len(evidence),
        "errors": errors,
    }
    print(json.dumps(report, ensure_ascii=False, indent=2) if args.json else
          f"{report['result']}: {report['passed']}/{report['scenarios']} scenarios, "
          f"{len(errors)} errors")
    return 0 if not errors else 1


if __name__ == "__main__":
    sys.exit(main())
