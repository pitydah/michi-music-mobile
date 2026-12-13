"""Shared temporary-repository fixture for SCI-R3 gate and supervisor tests."""

from __future__ import annotations

import json
import shutil
import subprocess
import sys
from pathlib import Path

REAL_ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(REAL_ROOT / "tools"))
import sci_r3_matrices as matrices  # noqa: E402


def run(root: Path, *args: str) -> str:
    proc = subprocess.run(args, cwd=root, text=True, capture_output=True)
    if proc.returncode != 0:
        raise RuntimeError(f"{args} failed: {proc.stderr}")
    return proc.stdout.strip()


def make_repo(root: Path, scenarios: int = 120) -> Path:
    root.mkdir(parents=True, exist_ok=True)
    docs = root / "docs" / "development" / "super-cross-integration"
    docs.mkdir(parents=True, exist_ok=True)
    shutil.copy(REAL_ROOT / "docs/development/super-cross-integration/SCI_R3_CRITERIOS_ORIGINALES.md",
                docs / "SCI_R3_CRITERIOS_ORIGINALES.md")
    backlog = matrices.build_backlog(root)
    (docs / "SCI_R3_BACKLOG.json").write_text(
        json.dumps(backlog, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    (docs / "SCI_ORIGINAL_CRITERIA_TRACEABILITY.md").write_text(
        matrices.render_traceability(backlog, root), encoding="utf-8")

    matrix = json.loads((REAL_ROOT / "docs/development/super-cross-integration/SCI_R3_ADVERSARIAL_MATRIX.json").read_text())
    matrix["scenarios"] = matrix["scenarios"][:scenarios]
    for index, row in enumerate(matrix["scenarios"], 1):
        row["id"] = f"SCN-{index:03d}"
        row.update(test=None, result="NOT_RUN", sha=None, status="PENDING")
    (docs / "SCI_R3_ADVERSARIAL_MATRIX.json").write_text(
        json.dumps(matrix, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    (docs / "SCI_R3_EVIDENCE.jsonl").write_text("", encoding="utf-8")
    (root / "README.md").write_text("fixture\n", encoding="utf-8")
    test_dir = root / "player/src/test/java"
    test_dir.mkdir(parents=True, exist_ok=True)
    (test_dir / "FixtureSymbols.kt").write_text(
        "class FixtureSymbols { fun fixtureScenario() {} }\n", encoding="utf-8")

    run(root, "git", "init", "-q")
    run(root, "git", "checkout", "-q", "-b", "fix/sci-r1-unified-playback-authority")
    run(root, "git", "config", "user.email", "test@example.invalid")
    run(root, "git", "config", "user.name", "SCI Test")
    run(root, "git", "add", "-A")
    run(root, "git", "commit", "-q", "-m", "fixture")
    tip = run(root, "git", "rev-parse", "HEAD")
    branch = run(root, "git", "rev-parse", "--abbrev-ref", "HEAD")
    state = {
        "sprint": "SCI-R3",
        "iteration": 0,
        "head": tip,
        "branch": branch,
        "active_task": None,
        "flags": {
            "G1_TERMINAL_CONTRACT_VERIFIED": False,
            "G2_SEMANTIC_CERTIFICATION_VERIFIED": False,
            "G3_TERMINAL_RELEASE_GATE_VERIFIED": False,
            "SCI_SOFTWARE_INTEGRATION_COMPLETE": False,
            "SCI_INTEGRATION_COMPLETE": False,
            "PHYSICAL_CERTIFICATION": "PENDING",
            "RELEASE_GO": False,
            "SCI_R3_COMPLETE": False,
        },
    }
    (docs / "SCI_R3_EXECUTION_STATE.json").write_text(
        json.dumps(state, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    commit(root, "state")
    return root


def read_backlog(root: Path) -> dict:
    return json.loads((root / "docs/development/super-cross-integration/SCI_R3_BACKLOG.json").read_text())


def write_backlog(root: Path, backlog: dict) -> None:
    docs = root / "docs/development/super-cross-integration"
    (docs / "SCI_R3_BACKLOG.json").write_text(
        json.dumps(backlog, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    (docs / "SCI_ORIGINAL_CRITERIA_TRACEABILITY.md").write_text(
        matrices.render_traceability(backlog, root), encoding="utf-8")


def write_evidence(root: Path, records: list[dict]) -> None:
    path = root / "docs/development/super-cross-integration/SCI_R3_EVIDENCE.jsonl"
    path.write_text("\n".join(json.dumps(record) for record in records) + ("\n" if records else ""),
                    encoding="utf-8")


def read_state(root: Path) -> dict:
    return json.loads((root / "docs/development/super-cross-integration/SCI_R3_EXECUTION_STATE.json").read_text())


def write_state(root: Path, state: dict) -> None:
    path = root / "docs/development/super-cross-integration/SCI_R3_EXECUTION_STATE.json"
    path.write_text(json.dumps(state, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")


def commit(root: Path, message: str) -> str:
    run(root, "git", "add", "-A")
    run(root, "git", "commit", "-q", "-m", message)
    return run(root, "git", "rev-parse", "HEAD")
