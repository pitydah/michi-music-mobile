"""Supervisor tests: lock, approvals, budget, progress and scheduler reachability.

No model call is made: `--opencode-bin` points at a local fake that only edits
the temporary fixture repository.
"""

from __future__ import annotations

import fcntl
import json
import os
import subprocess
import sys
import tempfile
import time
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import sci_r3_fixture as fixture  # noqa: E402
import sci_r3_supervisor as supervisor  # noqa: E402

SUPERVISOR = fixture.REAL_ROOT / "tools" / "sci_r3_supervisor.py"

FAKE = """#!/usr/bin/env python3
import json, os, subprocess, sys, time
from pathlib import Path

REAL = Path(REAL_ROOT)
sys.path.insert(0, str(REAL / 'tools'))
import sci_r3_matrices as matrices

mode = MODE
root = Path(os.environ['SCI_R3_WORKDIR'])
docs = root / 'docs/development/super-cross-integration'

def head():
    return subprocess.check_output(['git', 'rev-parse', 'HEAD'], cwd=root, text=True).strip()

def rewrite(backlog):
    (docs / 'SCI_R3_BACKLOG.json').write_text(
        json.dumps(backlog, ensure_ascii=False, indent=2) + '\\n')
    (docs / 'SCI_ORIGINAL_CRITERIA_TRACEABILITY.md').write_text(
        matrices.render_traceability(backlog, root))

if mode == 'progress':
    path = docs / 'SCI_R3_BACKLOG.json'
    backlog = json.loads(path.read_text())
    for entry in backlog['tasks']:
        if entry['id'] == 'INF-01':
            entry['status'] = 'VERIFIED'
            entry['implementation'] = ['README.md']
    rewrite(backlog)
    with (docs / 'SCI_R3_EVIDENCE.jsonl').open('a') as handle:
        handle.write(json.dumps({'id': 'AUTO-1', 'task_id': 'INF-01', 'kind': 'test',
            'sha': head(), 'command': 'fake', 'result': 'PASS', 'exit_code': 0,
            'paths': ['README.md']}) + '\\n')
elif mode == 'evidence_only':
    with (docs / 'SCI_R3_EVIDENCE.jsonl').open('a') as handle:
        handle.write(json.dumps({'id': 'AUTO-2', 'task_id': 'INF-01', 'kind': 'test',
            'sha': head(), 'command': 'fake', 'result': 'PASS', 'exit_code': 0,
            'paths': ['README.md']}) + '\\n')
elif mode == 'docs':
    (docs / 'SCI_R3_CHECKPOINT.md').write_text('# rewritten checkpoint\\n')
elif mode == 'denied':
    print('! permission requested: shell (ls); auto-rejecting')
    print('Error: This non-interactive run cannot ask the user for permission, '
          'so the request was rejected. Continue without this action.')
elif mode == 'partial':
    path = docs / 'SCI_R3_BACKLOG.json'
    backlog = json.loads(path.read_text())
    for entry in backlog['tasks']:
        if entry['id'] == 'TOUCH-15':
            entry['status'] = 'IMPLEMENTED'
            entry['implementation'] = ['README.md']
    rewrite(backlog)
    with (docs / 'SCI_R3_EVIDENCE.jsonl').open('a') as handle:
        handle.write(json.dumps({'id': 'AUTO-P', 'task_id': 'TOUCH-15', 'kind': 'test',
            'sha': head(), 'command': 'fake partial check', 'result': 'PASS', 'exit_code': 0,
            'paths': ['README.md']}) + '\\n')
elif mode == 'duplicate':
    path = docs / 'SCI_R3_EVIDENCE.jsonl'
    count = len([l for l in path.read_text().splitlines() if l.strip()]) if path.exists() else 0
    with path.open('a') as handle:
        handle.write(json.dumps({'id': 'AUTO-D%d' % (count + 1), 'task_id': 'INF-01',
            'kind': 'test', 'sha': head(), 'command': 'same command', 'result': 'PASS',
            'exit_code': 0, 'paths': ['README.md']}) + '\\n')
elif mode == 'fail_record':
    with (docs / 'SCI_R3_EVIDENCE.jsonl').open('a') as handle:
        handle.write(json.dumps({'id': 'AUTO-F', 'task_id': 'INF-01', 'kind': 'test',
            'sha': head(), 'command': 'fake failing check', 'result': 'FAIL', 'exit_code': 1,
            'paths': ['README.md']}) + '\\n')
elif mode == 'sleep':
    time.sleep(4)
sys.exit(0)
"""


class SupervisorTest(unittest.TestCase):
    def setUp(self) -> None:
        self._tmp = tempfile.TemporaryDirectory()
        self.root = fixture.make_repo(Path(self._tmp.name))
        self.bin = Path(self._tmp.name) / "fake-opencode"
        self.write_fake("noop")

    def tearDown(self) -> None:
        self._tmp.cleanup()

    def write_fake(self, mode: str) -> None:
        self.bin.write_text(FAKE.replace("MODE", repr(mode)).replace("REAL_ROOT", repr(str(fixture.REAL_ROOT))), encoding="utf-8")
        self.bin.chmod(0o755)

    def run_supervisor(self, *args: str, env: dict | None = None,
                       timeout: int = 180) -> subprocess.CompletedProcess:
        command = [sys.executable, str(SUPERVISOR), "--root", str(self.root),
                   "--opencode-bin", str(self.bin), *args]
        merged = dict(os.environ)
        merged.pop("SCI_R3_SUPERVISOR_ACTIVE", None)
        merged["SCI_R3_WORKDIR"] = str(self.root)
        if env:
            merged.update(env)
        return subprocess.run(command, cwd=str(self.root), text=True, capture_output=True,
                              env=merged, timeout=timeout)

    def live(self) -> dict:
        return json.loads((self.root / ".sci-r3" / "state.json").read_text())

    # --- dry run ---------------------------------------------------------

    def test_dry_run_selects_batch(self) -> None:
        proc = self.run_supervisor("--dry-run")
        self.assertEqual(proc.returncode, 0, proc.stderr)
        self.assertIn("batch=TOUCH-15", proc.stdout)
        self.assertIn("SCI_R3_MASTER_MANDATE", proc.stdout)

    def test_dry_run_does_not_mutate_the_worktree(self) -> None:
        before = fixture.run(self.root, "git", "status", "--porcelain")
        live_before = (self.root / ".sci-r3" / "state.json").read_bytes() \
            if (self.root / ".sci-r3" / "state.json").exists() else None
        proc = self.run_supervisor("--dry-run")
        self.assertEqual(proc.returncode, 0, proc.stderr)
        self.assertEqual(before, fixture.run(self.root, "git", "status", "--porcelain"))
        live_after = (self.root / ".sci-r3" / "state.json").read_bytes() \
            if (self.root / ".sci-r3" / "state.json").exists() else None
        self.assertEqual(live_before, live_after)
        self.assertFalse((self.root / ".sci-r3" / "logs").exists())

    # --- lock ------------------------------------------------------------

    def test_lock_blocks_second_instance(self) -> None:
        lock = self.root / ".sci-r3" / "supervisor.lock"
        lock.parent.mkdir(parents=True, exist_ok=True)
        fd = os.open(lock, os.O_CREAT | os.O_RDWR, 0o600)
        try:
            fcntl.flock(fd, fcntl.LOCK_EX | fcntl.LOCK_NB)
            proc = self.run_supervisor("--dry-run")
            self.assertEqual(proc.returncode, 3, proc.stdout + proc.stderr)
        finally:
            os.close(fd)

    def test_lock_is_released_after_the_process_dies(self) -> None:
        lock = self.root / ".sci-r3" / "supervisor.lock"
        lock.parent.mkdir(parents=True, exist_ok=True)
        lock.write_text(json.dumps({"pid": 999999, "started_at": "stale"}))
        proc = self.run_supervisor("--dry-run")
        self.assertEqual(proc.returncode, 0, proc.stdout + proc.stderr)

    def test_nested_launch_is_refused(self) -> None:
        proc = self.run_supervisor("--dry-run", env={"SCI_R3_SUPERVISOR_ACTIVE": "1"})
        self.assertEqual(proc.returncode, 30)

    # --- approvals -------------------------------------------------------

    def test_permission_rejection_pauses_without_strikes(self) -> None:
        self.write_fake("denied")
        proc = self.run_supervisor("--max-iterations", "3")
        self.assertEqual(proc.returncode, 11, proc.stdout + proc.stderr)
        live = self.live()
        self.assertIn("PAUSED_PERMISSION", live["last_result"])
        self.assertEqual(live["task_strikes"], {})
        self.assertEqual(live["avoided"], [])

    def test_noninteractive_approval_is_explicit_and_logged(self) -> None:
        self.write_fake("noop")
        self.run_supervisor("--max-iterations", "1", "--approve-noninteractive")
        live = self.live()
        self.assertTrue(live["mode"]["approve_noninteractive"])
        log = next((self.root / ".sci-r3" / "logs").glob("iteration-0001.log")).read_text()
        self.assertIn("--auto", log)
        self.assertIn("--agent build", log)

    def test_default_mode_never_adds_auto(self) -> None:
        self.run_supervisor("--max-iterations", "1")
        log = next((self.root / ".sci-r3" / "logs").glob("iteration-0001.log")).read_text()
        self.assertNotIn("--auto", log)
        self.assertFalse(self.live()["mode"]["approve_noninteractive"])

    # --- budget ----------------------------------------------------------

    def test_iteration_limit_counts_only_this_invocation(self) -> None:
        (self.root / ".sci-r3").mkdir(exist_ok=True)
        fixture.write_state(self.root, {**fixture.read_state(self.root),
                                        "iteration": 7, "run_iterations": 0})
        (self.root / ".sci-r3" / "state.json").write_text(
            json.dumps({"iteration": 7, "run_iterations": 0, "task_strikes": {},
                        "avoided": [], "lane": "defect"}), encoding="utf-8")
        proc = self.run_supervisor("--max-iterations", "1")
        self.assertEqual(proc.returncode, 10, proc.stdout + proc.stderr)
        logs = sorted((self.root / ".sci-r3" / "logs").glob("iteration-*.log"))
        self.assertEqual(len(logs), 1)
        self.assertEqual(self.live()["iteration"], 8)
        self.assertIn("invocation limit 1", self.live()["last_result"])

    def test_ci_state_classification(self) -> None:
        cases = {
            "no CI evidence to verify": "missing",
            "run conclusion 'failure'": "failed",
            "jobs not 9/9 (8)": "failed",
            "run head does not match the evidenced code tree": "stale",
            "gh run view failed: timeout": "unavailable",
            "": "pending",
        }
        for detail, expected in cases.items():
            result = {"checks": [{"name": "remote_ci_matches_evidence", "ok": False,
                                  "detail": detail}]}
            self.assertEqual(supervisor.ci_state(result)[0], expected, detail)

    def run_main(self, *args: str) -> int:
        """Run supervisor.main() in-process so gate stubs apply."""
        previous = sys.argv
        os.environ.pop("SCI_R3_SUPERVISOR_ACTIVE", None)
        sys.argv = ["sci_r3_supervisor.py", "--root", str(self.root),
                    "--opencode-bin", str(self.bin), *args]
        try:
            return supervisor.main()
        finally:
            sys.argv = previous

    def test_ready_candidate_without_ci_pauses_without_waiting(self) -> None:
        """LOOP-10: a valid local candidate must not enter a blind wait."""
        original = supervisor.gate.evaluate
        supervisor.gate.evaluate = lambda root, verify_ci=False: {
            "verdict": "CONTINUE", "code": 10, "phase": "READY_FOR_REMOTE_VERIFICATION",
            "head": "a" * 40, "branch": "fix/sci-r1-unified-playback-authority",
            "counts": {}, "checks": [], "next_task": "INF-07", "computed_flags": {},
        }
        started = time.monotonic()
        try:
            code = self.run_main("--ci-retry-seconds", "30")
        finally:
            supervisor.gate.evaluate = original
        elapsed = time.monotonic() - started
        self.assertEqual(code, 20)
        self.assertLess(elapsed, 20, "the supervisor waited instead of pausing")
        self.assertIn("PAUSED_EXTERNAL", self.live()["last_result"])

    def test_failed_ci_run_returns_to_development(self) -> None:
        """LOOP-10: a failed run must not be retried forever."""
        original = supervisor.gate.evaluate

        def fake(root, verify_ci=False):
            return {
                "verdict": "CONTINUE", "code": 10, "phase": "REMOTE_CI_PENDING",
                "head": "a" * 40, "branch": "fix/sci-r1-unified-playback-authority",
                "counts": {}, "next_task": "INF-07", "computed_flags": {},
                "checks": [{"name": "remote_ci_matches_evidence", "ok": False,
                            "detail": "run conclusion 'failure'" if verify_ci else ""}],
            }

        supervisor.gate.evaluate = fake
        try:
            code = self.run_main("--ci-retry-attempts", "1", "--ci-retry-seconds", "1")
        finally:
            supervisor.gate.evaluate = original
        self.assertEqual(code, 20)
        self.assertIn("CI_FAILED", self.live()["last_result"])
        self.assertEqual(self.live()["ci_failures"], 1)

    # --- progress --------------------------------------------------------

    def test_new_executed_evidence_counts_as_progress(self) -> None:
        """E03: a new executed result is progress even before the task closes."""
        self.write_fake("evidence_only")
        proc = self.run_supervisor("--max-iterations", "1", "--task-max-strikes", "2")
        self.assertEqual(proc.returncode, 10, proc.stdout + proc.stderr)
        self.assertIn("PROGRESS", self.live()["last_result"])

    def test_failed_record_is_not_progress(self) -> None:
        self.write_fake("fail_record")
        proc = self.run_supervisor("--max-iterations", "1", "--task-max-strikes", "2")
        self.assertEqual(proc.returncode, 10, proc.stdout + proc.stderr)
        self.assertIn("NO_PROGRESS", self.live()["last_result"])

    def test_verified_task_counts_as_progress(self) -> None:
        self.write_fake("progress")
        proc = self.run_supervisor("--max-iterations", "1")
        self.assertEqual(proc.returncode, 10, proc.stdout + proc.stderr)
        self.assertIn("PROGRESS", self.live()["last_result"])
        self.assertEqual(self.live()["task_strikes"].get("INF-01", 0), 0)

    def test_document_only_change_is_not_progress(self) -> None:
        self.write_fake("docs")
        proc = self.run_supervisor("--max-iterations", "1", "--task-max-strikes", "2")
        self.assertEqual(proc.returncode, 10, proc.stdout + proc.stderr)
        self.assertIn("NO_PROGRESS", self.live()["last_result"])

    def test_strikes_are_tracked_per_task(self) -> None:
        proc = self.run_supervisor("--max-iterations", "1", "--task-max-strikes", "2")
        self.assertEqual(proc.returncode, 10, proc.stdout + proc.stderr)
        strikes = self.live()["task_strikes"]
        self.assertTrue(strikes)
        self.assertNotIn(",", "".join(strikes))

    def test_budget_stops_the_running_child(self) -> None:
        """E01: --max-hours must bound the child already executing."""
        self.write_fake("sleep")
        started = time.monotonic()
        proc = self.run_supervisor("--max-iterations", "1", "--max-hours", "0.0006",
                                   "--iteration-timeout", "60")
        elapsed = time.monotonic() - started
        self.assertEqual(proc.returncode, 10, proc.stdout + proc.stderr)
        self.assertIn("PAUSED_BUDGET", self.live()["last_result"])
        self.assertLess(elapsed, 3.5, "the child was not stopped by the budget")
        meta = json.loads((self.root / ".sci-r3" / "logs" / "iteration-0001.meta.json").read_text())
        self.assertEqual(meta["outcome"], "paused_budget")

    def test_publish_guard_rejects_protected_or_unknown_targets(self) -> None:
        ok, reason = supervisor.publish_guard(self.root, "master", "origin", "")
        self.assertFalse(ok)
        self.assertIn("protected", reason)
        ok, reason = supervisor.publish_guard(self.root, "feature", "nope", "")
        self.assertFalse(ok)
        ok, reason = supervisor.publish_guard(self.root, "feature", "origin", "other/repo")
        self.assertFalse(ok)

    def test_publish_is_off_unless_authorized(self) -> None:
        original = supervisor.gate.evaluate
        supervisor.gate.evaluate = lambda root, verify_ci=False: {
            "verdict": "CONTINUE", "code": 10, "phase": "READY_FOR_REMOTE_VERIFICATION",
            "head": "a" * 40, "branch": "fix/sci-r1-unified-playback-authority",
            "counts": {}, "checks": [], "next_task": "INF-07", "computed_flags": {},
        }
        try:
            code = self.run_main("--ci-retry-seconds", "1")
        finally:
            supervisor.gate.evaluate = original
        self.assertEqual(code, 20)
        self.assertIn("not authorized", self.live()["last_result"])

    def test_partial_implementation_counts_as_progress(self) -> None:
        """E03: real work in progress is not punished while a task stays open."""
        self.write_fake("partial")
        proc = self.run_supervisor("--max-iterations", "1")
        self.assertEqual(proc.returncode, 10, proc.stdout + proc.stderr)
        self.assertIn("PROGRESS", self.live()["last_result"])

    def test_duplicate_evidence_signature_is_not_progress(self) -> None:
        self.write_fake("duplicate")
        # Iteration 1 appends a new executed result; iteration 2 appends the same
        # task/kind/command/sha again, which must not count.
        proc = self.run_supervisor("--max-iterations", "2", "--task-max-strikes", "3")
        self.assertEqual(proc.returncode, 10, proc.stdout + proc.stderr)
        self.assertIn("NO_PROGRESS", self.live()["last_result"])

    def test_iteration_metadata_is_written(self) -> None:
        self.run_supervisor("--max-iterations", "1")
        meta = self.root / ".sci-r3" / "logs" / "iteration-0001.meta.json"
        self.assertTrue(meta.exists())
        payload = json.loads(meta.read_text())
        self.assertEqual(payload["agent"], "build")
        self.assertEqual(payload["model"], "deepseek/deepseek-flash")
        self.assertIn("outcome", payload)

    # --- re-open ---------------------------------------------------------

    def _invalidate(self) -> None:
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

    def test_dry_run_reports_reopen_without_writing(self) -> None:
        self._invalidate()
        proc = self.run_supervisor("--dry-run")
        self.assertEqual(proc.returncode, 30, proc.stdout + proc.stderr)
        self.assertIn("would_reopen=INF-01", proc.stdout)
        task = next(entry for entry in fixture.read_backlog(self.root)["tasks"]
                    if entry["id"] == "INF-01")
        self.assertEqual(task["status"], "VERIFIED")

    def test_invalidated_evidence_is_reopened(self) -> None:
        self._invalidate()
        proc = self.run_supervisor("--max-iterations", "1")
        self.assertEqual(proc.returncode, 10, proc.stdout + proc.stderr)
        task = next(entry for entry in fixture.read_backlog(self.root)["tasks"]
                    if entry["id"] == "INF-01")
        self.assertEqual(task["status"], "REOPENED")
        self.assertIn("Evidencia invalidada", task.get("reopen_reason", ""))

    def test_shared_evidence_keeps_a_verified_criterion(self) -> None:
        """A shared record whose task_id names another task still accredits."""
        backlog = fixture.read_backlog(self.root)
        target = next(entry for entry in backlog["tasks"] if entry["id"] == "INF-01")
        other = next(entry for entry in backlog["tasks"] if entry["id"] == "INF-02")
        sha = fixture.run(self.root, "git", "rev-parse", "HEAD")
        target.update(status="VERIFIED", implementation=["README.md"], evidence=["E-SHARED"])
        other.update(status="VERIFIED", implementation=["README.md"], evidence=["E-SHARED"])
        fixture.write_backlog(self.root, backlog)
        fixture.write_evidence(self.root, [{
            "id": "E-SHARED", "task_id": "INF-02", "kind": "test", "sha": sha,
            "command": "shared suite", "result": "PASS", "exit_code": 0,
            "paths": ["README.md"], "covers": ["INF-01", "INF-02"],
            "created_at": "2026-12-12T00:00:00+00:00"}])
        fixture.commit(self.root, "shared evidence")
        state = fixture.read_state(self.root)
        state["head"] = fixture.run(self.root, "git", "rev-parse", "HEAD")
        fixture.write_state(self.root, state)
        fixture.commit(self.root, "state head")
        proc = self.run_supervisor("--dry-run")
        self.assertEqual(proc.returncode, 0, proc.stdout + proc.stderr)
        self.assertNotIn("would_reopen", proc.stdout)

    # --- scheduler -------------------------------------------------------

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

    def test_inf05_is_selectable_without_pending_scenarios(self) -> None:
        """The matrix denominator still needs consolidation even when no
        scenario is pending: the terminal task must stay reachable."""
        backlog = fixture.read_backlog(self.root)
        for entry in backlog["tasks"]:
            if entry["kind"] == "defect":
                entry["status"] = "VERIFIED"
        matrix_path = self.root / "docs/development/super-cross-integration/SCI_R3_ADVERSARIAL_MATRIX.json"
        matrix = json.loads(matrix_path.read_text())
        for row in matrix["scenarios"]:
            row["status"] = "PASS"
        matrix["minimum"] = 100
        matrix_path.write_text(json.dumps(matrix), encoding="utf-8")
        batch = supervisor.select_batch(self.root, backlog, set(), "infrastructure")
        ids = [item["id"] for item in batch]
        self.assertIn("INF-05", ids)
        self.assertEqual(ids[0], "INF-05")

    def test_avoided_task_is_not_a_closed_task(self) -> None:
        backlog = fixture.read_backlog(self.root)
        all_ids = {entry["id"] for entry in backlog["tasks"]}
        for entry in backlog["tasks"]:
            if entry["kind"] == "criterion":
                entry["status"] = "VERIFIED"
        matrix_path = self.root / "docs/development/super-cross-integration/SCI_R3_ADVERSARIAL_MATRIX.json"
        matrix = json.loads(matrix_path.read_text())
        for row in matrix["scenarios"]:
            row["status"] = "PASS"
        matrix_path.write_text(json.dumps(matrix), encoding="utf-8")
        backlog["adaptations"]["status"] = "COMPLETE"
        # INF-07 avoided must not be reported as done: nothing else remains.
        batch = supervisor.select_batch(self.root, backlog, {"INF-07"}, "infrastructure")
        self.assertTrue(all(item["id"] in all_ids for item in batch))
        self.assertNotIn("INF-07", [item["id"] for item in batch])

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

    def test_new_p0_defect_blocks_completion(self) -> None:
        backlog = fixture.read_backlog(self.root)
        backlog["tasks"].append({
            "id": "LOOP-99", "kind": "defect", "priority": "P0", "status": "PENDING",
            "dependencies": [], "contract": "new integration defect", "implementation": [],
            "evidence": [], "verification": [], "blocker": None, "next_action": "fix",
        })
        fixture.write_backlog(self.root, backlog)
        batch = supervisor.select_batch(self.root, backlog, set(), "defect")
        self.assertEqual(batch[0]["id"], "LOOP-99")

    def test_stale_state_head_is_reported_by_dry_run(self) -> None:
        state = fixture.read_state(self.root)
        state["head"] = "1" * 40
        fixture.write_state(self.root, state)
        fixture.commit(self.root, "stale state head")
        proc = self.run_supervisor("--dry-run")
        self.assertEqual(proc.returncode, 30, proc.stdout + proc.stderr)
        self.assertIn("gate=ERROR", proc.stdout)

    def test_stale_state_head_is_repaired_by_a_real_run(self) -> None:
        state = fixture.read_state(self.root)
        state["head"] = "1" * 40
        fixture.write_state(self.root, state)
        fixture.commit(self.root, "stale state head")
        proc = self.run_supervisor("--max-iterations", "1")
        self.assertEqual(proc.returncode, 10, proc.stdout + proc.stderr)
        repaired = fixture.read_state(self.root)
        self.assertNotEqual(repaired["head"], "1" * 40)


if __name__ == "__main__":
    unittest.main()
