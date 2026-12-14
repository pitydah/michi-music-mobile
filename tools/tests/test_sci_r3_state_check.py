"""Tests proving the SCI-R3 persistent state check accepts a resumable bundle
and rejects corrupted durable state. INF-01."""

from __future__ import annotations

import json
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))
import sci_r3_state_check as check  # noqa: E402

DOCS = "docs/development/super-cross-integration"


def run(root: Path, *args: str) -> str:
    proc = subprocess.run(args, cwd=root, text=True, capture_output=True)
    if proc.returncode != 0:
        raise RuntimeError(f"{args} failed: {proc.stderr}")
    return proc.stdout.strip()


def make_bundle(root: Path, tasks: int = 194) -> Path:
    docs = root / DOCS
    docs.mkdir(parents=True, exist_ok=True)
    (docs / "SCI_R3_MASTER_MANDATE.md").write_text(
        "# mandate\n\n" + ("Recovery contract. " * 40) + "\n## Terminal conditions\n## State authority\n",
        encoding="utf-8")
    (root / "README.md").write_text("fixture\n", encoding="utf-8")
    run(root, "git", "init", "-q")
    run(root, "git", "checkout", "-q", "-b", "fix/sci-r1-unified-playback-authority")
    run(root, "git", "config", "user.email", "test@example.invalid")
    run(root, "git", "config", "user.name", "SCI Test")
    entries = []
    for index in range(tasks):
        entries.append({
            "id": f"T-{index:03d}", "status": "PENDING", "implementation": [], "evidence": [],
        })
    backlog = {
        "sprint": "SCI-R3",
        "branch": "fix/sci-r1-unified-playback-authority",
        "tasks": entries,
        "denominators": {"criteria_active": 170, "scenarios_minimum": 120},
    }
    (docs / "SCI_R3_BACKLOG.json").write_text(json.dumps(backlog), encoding="utf-8")
    (docs / "SCI_R3_EVIDENCE.jsonl").write_text(
        json.dumps({"id": "EV-1", "task_id": "T-000", "kind": "test",
                    "sha": "0" * 40, "command": "true", "result": "PASS",
                    "exit_code": 0, "paths": []}) + "\n", encoding="utf-8")
    state = {
        "sprint": "SCI-R3", "branch": "fix/sci-r1-unified-playback-authority",
        "head": "0" * 40, "gate_head": "0" * 40, "next_task": "T-000",
        "flags": {"SCI_R3_COMPLETE": False},
    }
    (docs / "SCI_R3_EXECUTION_STATE.json").write_text(json.dumps(state), encoding="utf-8")
    (docs / "SCI_R3_CHECKPOINT.md").write_text(
        "# checkpoint\n\n- Branch: `fix/sci-r1-unified-playback-authority`\n- Gate: **CONTINUE** (10)\n"
        + ("Derived projection. " * 10), encoding="utf-8")
    run(root, "git", "add", "-A")
    run(root, "git", "commit", "-q", "-m", "fixture")
    tip = run(root, "git", "rev-parse", "HEAD")
    state["head"] = tip
    state["gate_head"] = tip
    (docs / "SCI_R3_EXECUTION_STATE.json").write_text(json.dumps(state), encoding="utf-8")
    run(root, "git", "add", "-A")
    run(root, "git", "commit", "-q", "-m", "state")
    return root


class StateCheckTest(unittest.TestCase):
    def setUp(self) -> None:
        self._tmp = tempfile.TemporaryDirectory()
        self.root = make_bundle(Path(self._tmp.name))

    def tearDown(self) -> None:
        self._tmp.cleanup()

    def test_a_resumable_bundle_passes(self) -> None:
        errors, summary = check.load_bundle(self.root)
        self.assertEqual(errors, [])
        self.assertEqual(summary["tasks"], 194)
        self.assertEqual(summary["criteria"], 170)
        self.assertEqual(check.main(["--root", str(self.root)]), 0)

    def test_a_corrupt_evidence_line_fails(self) -> None:
        path = self.root / DOCS / "SCI_R3_EVIDENCE.jsonl"
        path.write_text(path.read_text(encoding="utf-8") + "{not json}\n", encoding="utf-8")
        errors, _ = check.load_bundle(self.root)
        self.assertTrue(any("evidence line" in error for error in errors), errors)

    def test_duplicate_evidence_ids_fail(self) -> None:
        path = self.root / DOCS / "SCI_R3_EVIDENCE.jsonl"
        line = path.read_text(encoding="utf-8").splitlines()[0]
        path.write_text(line + "\n" + line + "\n", encoding="utf-8")
        errors, _ = check.load_bundle(self.root)
        self.assertTrue(any("not unique" in error for error in errors), errors)

    def test_a_pass_with_a_nonzero_exit_code_fails(self) -> None:
        path = self.root / DOCS / "SCI_R3_EVIDENCE.jsonl"
        record = json.loads(path.read_text(encoding="utf-8").splitlines()[0])
        record["exit_code"] = 1
        path.write_text(json.dumps(record) + "\n", encoding="utf-8")
        errors, _ = check.load_bundle(self.root)
        self.assertTrue(any("PASS with exit_code" in error for error in errors), errors)

    def test_a_state_head_that_is_not_an_ancestor_fails(self) -> None:
        path = self.root / DOCS / "SCI_R3_EXECUTION_STATE.json"
        state = json.loads(path.read_text(encoding="utf-8"))
        state["head"] = "1" * 40
        path.write_text(json.dumps(state), encoding="utf-8")
        errors, _ = check.load_bundle(self.root)
        self.assertTrue(any("not an ancestor" in error for error in errors), errors)

    def test_a_missing_next_task_fails(self) -> None:
        path = self.root / DOCS / "SCI_R3_EXECUTION_STATE.json"
        state = json.loads(path.read_text(encoding="utf-8"))
        state["next_task"] = "NOT-A-TASK"
        path.write_text(json.dumps(state), encoding="utf-8")
        errors, _ = check.load_bundle(self.root)
        self.assertTrue(any("next_task" in error for error in errors), errors)

    def test_a_verified_task_without_evidence_fails(self) -> None:
        path = self.root / DOCS / "SCI_R3_BACKLOG.json"
        backlog = json.loads(path.read_text(encoding="utf-8"))
        backlog["tasks"][0]["status"] = "VERIFIED"
        path.write_text(json.dumps(backlog), encoding="utf-8")
        errors, _ = check.load_bundle(self.root)
        self.assertTrue(any("VERIFIED without evidence" in error for error in errors), errors)
        self.assertTrue(any("VERIFIED without implementation" in error for error in errors), errors)


if __name__ == "__main__":
    unittest.main()
