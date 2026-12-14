#!/usr/bin/env python3
"""SCI-R3 resumable-state check (INF-01).

Proves that the persistent recovery artifacts exist, parse, agree with each
other and descend from the current HEAD, so a fresh session can resume without
conversational history and without inventing a new plan.

It is a structural check, not a certification: a green result says the durable
state is resumable, never that the sprint is complete.

Usage:
    python3 tools/sci_r3_state_check.py
    python3 tools/sci_r3_state_check.py --root <repo>
"""

from __future__ import annotations

import argparse
import json
import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
DOCS = "docs/development/super-cross-integration"
SHA = re.compile(r"^[0-9a-f]{40}$")
ALLOWED_STATUSES = {
    "PENDING", "IN_PROGRESS", "IMPLEMENTED", "VERIFYING", "VERIFIED",
    "FAILED", "REOPENED", "BLOCKED_EXTERNAL",
}
FROZEN_CRITERIA = 170
FROZEN_SCENARIOS = 120


def git(root: Path, *args: str) -> tuple[int, str]:
    proc = subprocess.run(("git",) + args, cwd=root, text=True, capture_output=True)
    return proc.returncode, proc.stdout.strip()


def is_ancestor(root: Path, sha: str, tip: str) -> bool:
    if not SHA.match(sha) or not SHA.match(tip):
        return False
    code, _ = git(root, "merge-base", "--is-ancestor", sha, tip)
    return code == 0


def load_bundle(root: Path) -> tuple[list[str], dict]:
    errors: list[str] = []
    docs = root / DOCS
    summary: dict = {}

    mandate = docs / "SCI_R3_MASTER_MANDATE.md"
    if not mandate.is_file() or len(mandate.read_text(encoding="utf-8").strip()) < 200:
        errors.append("mandate is missing or empty")

    backlog_path = docs / "SCI_R3_BACKLOG.json"
    state_path = docs / "SCI_R3_EXECUTION_STATE.json"
    evidence_path = docs / "SCI_R3_EVIDENCE.jsonl"
    checkpoint_path = docs / "SCI_R3_CHECKPOINT.md"
    backlog = state = None
    try:
        backlog = json.loads(backlog_path.read_text(encoding="utf-8"))
    except Exception as exc:  # noqa: BLE001
        errors.append(f"backlog is not readable JSON: {exc}")
    try:
        state = json.loads(state_path.read_text(encoding="utf-8"))
    except Exception as exc:  # noqa: BLE001
        errors.append(f"execution state is not readable JSON: {exc}")

    if isinstance(backlog, dict):
        tasks = backlog.get("tasks")
        if not isinstance(tasks, list) or not tasks:
            errors.append("backlog has no tasks")
            tasks = []
        ids = [task.get("id") for task in tasks]
        if len(set(ids)) != len(ids):
            errors.append("backlog task ids are not unique")
        for task in tasks:
            status = task.get("status")
            if status not in ALLOWED_STATUSES:
                errors.append(f"{task.get('id')}: unknown status {status!r}")
            if status == "VERIFIED":
                if not task.get("implementation"):
                    errors.append(f"{task.get('id')}: VERIFIED without implementation paths")
                if not task.get("evidence"):
                    errors.append(f"{task.get('id')}: VERIFIED without evidence ids")
        denominators = backlog.get("denominators") or {}
        if denominators.get("criteria_active") != FROZEN_CRITERIA:
            errors.append("criteria denominator changed")
        if denominators.get("scenarios_minimum") != FROZEN_SCENARIOS:
            errors.append("scenario denominator changed")
        summary["tasks"] = len(tasks)
        summary["criteria"] = denominators.get("criteria_active")
        summary["scenarios"] = denominators.get("scenarios_minimum")
        summary["branch"] = backlog.get("branch")

    records: list[dict] = []
    if not evidence_path.is_file():
        errors.append("evidence file is missing")
    else:
        for number, line in enumerate(evidence_path.read_text(encoding="utf-8").splitlines(), 1):
            if not line.strip():
                continue
            try:
                record = json.loads(line)
            except Exception as exc:  # noqa: BLE001
                errors.append(f"evidence line {number}: {exc}")
                continue
            missing = [field for field in ("id", "task_id", "kind", "sha", "command", "result")
                       if field not in record]
            if missing:
                errors.append(f"evidence line {number}: missing {missing}")
            if "paths" in record and not isinstance(record.get("paths"), list):
                errors.append(f"evidence line {number}: paths is not a list")
            if record.get("result") == "PASS" and record.get("exit_code") not in (0, None):
                errors.append(f"{record.get('id')}: PASS with exit_code {record.get('exit_code')!r}")
            records.append(record)
        ids = [record.get("id") for record in records]
        if len(set(ids)) != len(ids):
            errors.append("evidence ids are not unique")
        summary["evidence_records"] = len(records)

    if isinstance(state, dict):
        if backlog and state.get("branch") != backlog.get("branch"):
            errors.append("state branch does not match the backlog branch")
        for key in ("head", "gate_head"):
            if not SHA.match(str(state.get(key) or "")):
                errors.append(f"state {key} is not a commit sha")
        summary["state_head"] = state.get("head")
        summary["next_task"] = state.get("next_task")
        if backlog and state.get("next_task") not in {task.get("id") for task in backlog.get("tasks", [])}:
            errors.append("state next_task is not a backlog task")
        if not state.get("flags"):
            errors.append("state has no flags")

    if not checkpoint_path.is_file() or len(checkpoint_path.read_text(encoding="utf-8").strip()) < 100:
        errors.append("checkpoint is missing or empty")
    else:
        checkpoint = checkpoint_path.read_text(encoding="utf-8")
        if state and isinstance(state, dict) and str(state.get("branch") or "") not in checkpoint:
            errors.append("checkpoint does not name the state branch")
        if "Gate:" not in checkpoint:
            errors.append("checkpoint does not project the gate verdict")
        summary["checkpoint"] = True

    code, head = git(root, "rev-parse", "HEAD")
    if code != 0:
        errors.append("root is not a git worktree")
    else:
        summary["head"] = head
        if isinstance(state, dict):
            for key in ("head", "gate_head"):
                sha = str(state.get(key) or "")
                if SHA.match(sha) and not is_ancestor(root, sha, head):
                    errors.append(f"state {key} is not an ancestor of HEAD")
    return errors, summary


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root", type=Path, default=ROOT)
    args = parser.parse_args(argv)
    errors, summary = load_bundle(args.root.resolve())
    if errors:
        print("SCI-R3 persistent state is not resumable:")
        for error in errors:
            print(f"- {error}")
        return 2
    print("SCI-R3 persistent state is resumable: "
          f"{summary.get('tasks')} tasks, {summary.get('criteria')} criteria, "
          f"{summary.get('scenarios')} scenarios, {summary.get('evidence_records')} evidence records, "
          f"branch {summary.get('branch')}, head {str(summary.get('head'))[:8]}, "
          f"next {summary.get('next_task')}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
