"""LOOP-hardened supervisor tests: lock, stagnation isolation, real progress."""

from __future__ import annotations

import json
import os
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import sci_r3_fixture as fixture  # noqa: E402
import sci_r3_supervisor as supervisor  # noqa: E402

SUPERVISOR = fixture.REAL_ROOT / "tools" / "sci_r3_supervisor.py"


class SupervisorTest(unittest.TestCase):
    def setUp(self) -> None:
        self._tmp = tempfile.TemporaryDirectory()
        self.root = fixture.make_repo(Path(self._tmp.name))
        self.bin = Path(self._tmp.name) / "fake-opencode"
        self.write_fake("noop")

    def tearDown(self) -> None:
        self._tmp.cleanup()

    def write_fake(self, mode: str) -> None:
        self.bin.write_text(
            "#!/usr/bin/env python3\n"
            "import json, os, subprocess, sys\n"
            "from pathlib import Path\n"
            "mode = %r\n"
            "root = Path(os.environ['SCI_R3_WORKDIR'])\n"
            "docs = root / 'docs/development/super-cross-integration'\n"
            "if mode == 'progress':\n"
            "    head = subprocess.check_output(['git', 'rev-parse', 'HEAD'], cwd=root, text=True).strip()\n"
            "    path = docs / 'SCI_R3_EVIDENCE.jsonl'\n"
            "    with path.open('a') as handle:\n"
            "        handle.write(json.dumps({'id': 'AUTO-1', 'task_id': 'INF-01', 'kind': 'test',\n"
            "            'sha': head, 'command': 'fake', 'result': 'PASS',\n"
            "            'paths': ['README.md']}) + '\\n')\n"
            "elif mode == 'docs':\n"
            "    (docs / 'SCI_R3_CHECKPOINT.md').write_text('# rewritten checkpoint\\n')\n"
            "sys.exit(0)\n" % mode, encoding="utf-8")
        self.bin.chmod(0o755)

    def run_supervisor(self, *args: str, env: dict | None = None) -> subprocess.CompletedProcess:
        command = [sys.executable, str(SUPERVISOR), "--root", str(self.root),
                   "--opencode-bin", str(self.bin), *args]
        merged = dict(os.environ)
        merged.pop("SCI_R3_SUPERVISOR_ACTIVE", None)
        if env:
            merged.update(env)
        return subprocess.run(command, cwd=str(self.root), text=True, capture_output=True,
                              env=merged, timeout=180)

    def live(self) -> dict:
        return json.loads((self.root / ".sci-r3" / "state.json").read_text())

    def test_dry_run_selects_batch(self) -> None:
        proc = self.run_supervisor("--dry-run")
        self.assertEqual(proc.returncode, 0, proc.stderr)
        self.assertIn("batch=TOUCH-15", proc.stdout)
        self.assertIn("SCI_R3_MASTER_MANDATE", proc.stdout)

    def test_lock_blocks_second_instance(self) -> None:
        lock = self.root / ".sci-r3" / "supervisor.lock"
        lock.parent.mkdir(parents=True, exist_ok=True)
        lock.write_text(json.dumps({"pid": os.getpid(), "started_at": "now"}), encoding="utf-8")
        proc = self.run_supervisor("--dry-run")
        self.assertEqual(proc.returncode, 3)

    def test_nested_launch_is_refused(self) -> None:
        proc = self.run_supervisor("--dry-run", env={"SCI_R3_SUPERVISOR_ACTIVE": "1"})
        self.assertEqual(proc.returncode, 30)

    def test_failed_child_is_not_global_stagnation(self) -> None:
        # No semantic progress: the batch gets a strike, but the supervisor keeps
        # running and exits only because of the iteration limit.
        proc = self.run_supervisor("--max-iterations", "1", "--task-max-strikes", "2")
        self.assertEqual(proc.returncode, 10, proc.stdout + proc.stderr)
        self.assertTrue(any(value > 0 for value in self.live()["task_strikes"].values()))
        self.assertTrue(self.live()["avoided"])

    def test_document_only_change_is_not_progress(self) -> None:
        self.write_fake("docs")
        proc = self.run_supervisor("--max-iterations", "1", "--task-max-strikes", "2")
        self.assertEqual(proc.returncode, 10, proc.stdout + proc.stderr)
        self.assertIn("NO_PROGRESS", self.live()["last_result"])

    def test_evidence_progress_counts(self) -> None:
        self.write_fake("progress")
        proc = self.run_supervisor("--max-iterations", "1")
        self.assertEqual(proc.returncode, 10, proc.stdout + proc.stderr)
        self.assertIn("PROGRESS", self.live()["last_result"])

    def test_iteration_log_and_live_state_are_written(self) -> None:
        self.run_supervisor("--max-iterations", "1")
        logs = list((self.root / ".sci-r3" / "logs").glob("iteration-*.log"))
        self.assertTrue(logs)
        self.assertTrue((self.root / ".sci-r3" / "state.json").exists())

    def test_invalidated_evidence_is_reopened(self) -> None:
        backlog = fixture.read_backlog(self.root)
        task = next(entry for entry in backlog["tasks"] if entry["id"] == "INF-01")
        old_sha = fixture.run(self.root, "git", "rev-parse", "HEAD")
        task.update(status="VERIFIED", implementation=["README.md"], evidence=["E-OLD"])
        fixture.write_backlog(self.root, backlog)
        evidence = [{"id": "E-OLD", "task_id": "INF-01", "kind": "test", "sha": old_sha,
                     "command": "fixture", "result": "PASS", "exit_code": 0,
                     "paths": ["README.md"], "created_at": "2026-12-12T00:00:00+00:00"}]
        fixture.write_evidence(self.root, evidence)
        fixture.commit(self.root, "verified task")
        (self.root / "README.md").write_text("fixture changed after evidence\n", encoding="utf-8")
        fixture.commit(self.root, "invalidate evidence")
        proc = self.run_supervisor("--dry-run")
        self.assertEqual(proc.returncode, 0, proc.stderr)
        reopened = fixture.read_backlog(self.root)
        task = next(entry for entry in reopened["tasks"] if entry["id"] == "INF-01")
        self.assertEqual(task["status"], "REOPENED")
        self.assertIn("Evidencia invalidada", task.get("reopen_reason", ""))

    def test_scheduler_keeps_terminal_meta_work_eligible(self) -> None:
        backlog = fixture.read_backlog(self.root)
        backlog["adaptations"]["status"] = "PENDING"
        batch = supervisor.select_batch(self.root, backlog, set(), "infrastructure")
        self.assertEqual([item["id"] for item in batch], ["INF-06"])

        for entry in backlog["tasks"]:
            if entry["kind"] == "criterion":
                entry["status"] = "VERIFIED"
        backlog["adaptations"]["status"] = "COMPLETE"
        matrix_path = self.root / "docs/development/super-cross-integration/SCI_R3_ADVERSARIAL_MATRIX.json"
        matrix = json.loads(matrix_path.read_text())
        for row in matrix["scenarios"]:
            row["status"] = "PASS"
        matrix_path.write_text(json.dumps(matrix), encoding="utf-8")
        batch = supervisor.select_batch(self.root, backlog, set(), "infrastructure")
        self.assertEqual([item["id"] for item in batch], ["INF-07"])

    def test_p1_defect_is_executable(self) -> None:
        backlog = fixture.read_backlog(self.root)
        for entry in backlog["tasks"]:
            if entry["id"].startswith("MW-UI9-"):
                entry["status"] = "PENDING"
        defect = next(entry for entry in backlog["tasks"] if entry["id"] == "MW-UI9-11")
        defect["priority"] = "P1"
        defect["dependencies"] = []
        batch = supervisor.select_batch(self.root, backlog, set(), "defect")
        self.assertIn(defect["id"], [item["id"] for item in batch])

    def test_stale_state_head_is_repaired_not_fatal(self) -> None:
        state = fixture.read_state(self.root)
        state["head"] = "1" * 40
        fixture.write_state(self.root, state)
        fixture.commit(self.root, "stale state head")
        proc = self.run_supervisor("--dry-run")
        self.assertEqual(proc.returncode, 0, proc.stdout + proc.stderr)
        self.assertIn("batch=", proc.stdout)


if __name__ == "__main__":
    unittest.main()
