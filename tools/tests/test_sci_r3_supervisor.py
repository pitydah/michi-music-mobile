"""Supervisor tests: premature exit, stagnation, lock, nesting, progress."""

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

SUPERVISOR = fixture.REAL_ROOT / "tools" / "sci_r3_supervisor.py"


class SupervisorTest(unittest.TestCase):
    def setUp(self) -> None:
        self._tmp = tempfile.TemporaryDirectory()
        self.root = fixture.make_repo(Path(self._tmp.name))
        self.bin = Path(self._tmp.name) / "fake-opencode"
        self.write_fake("noop", "pass")

    def tearDown(self) -> None:
        self._tmp.cleanup()

    def write_fake(self, mode: str, body: str) -> None:
        self.bin.write_text(
            "#!/usr/bin/env python3\n"
            "import json, os, sys\n"
            "from pathlib import Path\n"
            "mode = %r\n"
            "root = Path(os.environ['SCI_R3_WORKDIR'])\n"
            "if mode == 'progress':\n"
            "    path = root / 'docs/development/super-cross-integration/SCI_R3_EVIDENCE.jsonl'\n"
            "    with path.open('a') as handle:\n"
            "        handle.write(json.dumps({'id': 'AUTO-1', 'task_id': 'INF-01', 'kind': 'test',\n"
            "            'sha': '0'*40, 'command': 'fake', 'result': 'PASS'}) + '\\n')\n"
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
                              env=merged, timeout=120)

    def test_dry_run_selects_task(self) -> None:
        proc = self.run_supervisor("--dry-run")
        self.assertEqual(proc.returncode, 0, proc.stderr)
        self.assertIn("next=INF-01", proc.stdout)
        self.assertIn("SCI_R3_MASTER_MANDATE", proc.stdout)

    def test_stale_state_head_is_repaired_not_fatal(self) -> None:
        state = fixture.read_state(self.root)
        state["head"] = "1" * 40
        fixture.write_state(self.root, state)
        fixture.commit(self.root, "stale state head")
        proc = self.run_supervisor("--dry-run")
        self.assertEqual(proc.returncode, 0, proc.stdout + proc.stderr)
        self.assertIn("next=INF-01", proc.stdout)

    def test_lock_blocks_second_instance(self) -> None:
        lock = self.root / "build" / "sci-r3-supervisor" / "sci_r3_supervisor.lock"
        lock.parent.mkdir(parents=True, exist_ok=True)
        lock.write_text(json.dumps({"pid": os.getpid(), "started_at": "now"}), encoding="utf-8")
        proc = self.run_supervisor("--dry-run")
        self.assertEqual(proc.returncode, 3)

    def test_nested_launch_is_refused(self) -> None:
        proc = self.run_supervisor("--dry-run", env={"SCI_R3_SUPERVISOR_ACTIVE": "1"})
        self.assertEqual(proc.returncode, 30)

    def test_premature_exit_without_progress_is_detected(self) -> None:
        proc = self.run_supervisor("--max-stagnation", "1", "--max-iterations", "2")
        self.assertEqual(proc.returncode, 20, proc.stdout + proc.stderr)
        state = fixture.read_state(self.root)
        self.assertIn("BLOCKED_STAGNATION", state.get("last_result", ""))

    def test_evidence_progress_continues(self) -> None:
        self.write_fake("progress", "")
        proc = self.run_supervisor("--max-iterations", "1")
        self.assertEqual(proc.returncode, 10, proc.stdout + proc.stderr)
        state = fixture.read_state(self.root)
        self.assertIn("PROGRESS", state.get("last_result", ""))

    def test_opencode_exit_zero_is_not_completion(self) -> None:
        proc = self.run_supervisor("--max-stagnation", "1")
        self.assertNotEqual(proc.returncode, 0)
        state = fixture.read_state(self.root)
        self.assertFalse(state["flags"]["SCI_R3_COMPLETE"])

    def test_iteration_log_is_written(self) -> None:
        self.write_fake("progress", "")
        self.run_supervisor("--max-iterations", "1")
        logs = list((self.root / "build" / "sci-r3-supervisor").glob("iteration-*.log"))
        self.assertTrue(logs)


if __name__ == "__main__":
    unittest.main()
