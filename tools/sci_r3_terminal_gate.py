#!/usr/bin/env python3
"""SCI-R3 independent terminal gate.

Reads the canonical backlog, evidence, adversarial matrix and Git state.  It
does not trust self-assigned task status: every VERIFIED task needs executed
evidence bound to an ancestor commit, existing productive paths, and no later
change to those paths.

Exit codes: 0 COMPLETE, 10 CONTINUE, 20 BLOCKED, 30 ERROR.
"""

from __future__ import annotations

import argparse
import json
import re
import subprocess
import sys
from datetime import datetime, timezone
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import sci_r3_matrices as matrices  # noqa: E402

ROOT = Path(__file__).resolve().parents[1]
BRANCH = "fix/sci-r1-unified-playback-authority"
COMPLETION_FLAGS = (
    "G1_TERMINAL_CONTRACT_VERIFIED",
    "G2_SEMANTIC_CERTIFICATION_VERIFIED",
    "G3_TERMINAL_RELEASE_GATE_VERIFIED",
    "SCI_SOFTWARE_INTEGRATION_COMPLETE",
    "SCI_INTEGRATION_COMPLETE",
    "RELEASE_GO",
    "SCI_R3_COMPLETE",
)
OPEN_STATUSES = {"PENDING", "IN_PROGRESS", "IMPLEMENTED", "VERIFYING", "REOPENED", "FAILED"}
EXECUTABLE_STATUSES = {"PENDING", "IN_PROGRESS", "IMPLEMENTED", "VERIFYING", "REOPENED"}


def now() -> str:
    return datetime.now(timezone.utc).replace(microsecond=0).isoformat()


def git(root: Path, *args: str) -> tuple[int, str]:
    proc = subprocess.run(["git", *args], cwd=root, text=True, capture_output=True)
    return proc.returncode, proc.stdout.strip()


def head(root: Path) -> str:
    code, out = git(root, "rev-parse", "HEAD")
    return out if code == 0 else ""


def branch(root: Path) -> str:
    code, out = git(root, "rev-parse", "--abbrev-ref", "HEAD")
    return out if code == 0 else ""


def is_ancestor(root: Path, sha: str, tip: str) -> bool:
    if not re.fullmatch(r"[0-9a-f]{40}", sha or ""):
        return False
    code, _ = git(root, "merge-base", "--is-ancestor", sha, tip)
    return code == 0


def later_changes(root: Path, sha: str, paths: list[str]) -> list[str]:
    existing = [path for path in paths if path]
    if not existing:
        return ["<no paths bound>"]
    code, out = git(root, "diff", "--name-only", f"{sha}..HEAD", "--", *existing)
    if code != 0:
        return ["<git diff failed>"]
    return [line for line in out.splitlines() if line.strip()]


def docs_only_since(root: Path, sha: str, tip: str) -> bool:
    """True when every change after sha is evidence documentation.

    CI runs on a code commit.  Committing the resulting evidence necessarily
    creates a descendant commit whose tree differs only in docs; that must not
    invalidate the CI evidence nor require an endless evidence-commit chain.
    """
    code, out = git(root, "diff", "--name-only", f"{sha}..{tip}")
    if code != 0:
        return False
    changed = [line for line in out.splitlines() if line.strip()]
    return all(path.startswith("docs/") for path in changed)


def load_json(path: Path):
    return json.loads(path.read_text(encoding="utf-8"))


def load_evidence(path: Path) -> tuple[list[dict], list[str]]:
    records: list[dict] = []
    errors: list[str] = []
    if not path.exists():
        return records, [f"missing {path.name}"]
    for number, line in enumerate(path.read_text(encoding="utf-8").splitlines(), 1):
        if not line.strip():
            continue
        try:
            record = json.loads(line)
        except json.JSONDecodeError as exc:
            errors.append(f"evidence line {number}: {exc}")
            continue
        for field in ("id", "task_id", "kind", "sha", "command", "result"):
            if field not in record:
                errors.append(f"evidence line {number}: missing {field}")
        records.append(record)
    if len({record.get("id") for record in records}) != len(records):
        errors.append("duplicate evidence ids")
    return records, errors


def evidence_for_task(task: dict, records: list[dict]) -> list[dict]:
    """Canonical resolver for direct and explicitly shared evidence.

    A shared record is valid for a task only when the task declares the
    evidence id AND the record's `covers` list contains that task id. Merely
    referencing a suite id is not semantic coverage.
    """
    declared = set(task.get("evidence") or [])
    resolved = []
    for record in records:
        if record.get("task_id") == task["id"]:
            resolved.append(record)
        elif record.get("id") in declared and task["id"] in (record.get("covers") or []):
            resolved.append(record)
    return resolved


def valid_evidence(root: Path, task: dict, records: list[dict], tip: str) -> tuple[list[dict], list[str]]:
    """Single source of truth for "this record really accredits this task".

    Used by the gate and by the supervisor's re-open pass so both cannot drift.
    A record accredits only when: result PASS, nonzero exit rejected, its sha is
    an ancestor of the evaluated tip, every declared path still exists, and no
    later commit touched those paths.
    """
    passing: list[dict] = []
    reasons: list[str] = []
    for record in evidence_for_task(task, records):
        label = record.get("id")
        if record.get("result") != "PASS":
            reasons.append(f"{label}: result {record.get('result')!r}")
            continue
        if record.get("exit_code") not in (None, 0):
            reasons.append(f"{label}: exit_code {record.get('exit_code')!r}")
            continue
        sha = record.get("sha") or ""
        if not is_ancestor(root, sha, tip):
            reasons.append(f"{label}: sha not an ancestor")
            continue
        paths = list(record.get("paths") or []) + list(task.get("implementation") or [])
        missing = [path for path in paths if path and not (root / path).exists()]
        if missing:
            reasons.append(f"{label}: missing paths {missing[:2]}")
            continue
        changed = later_changes(root, sha, paths)
        if changed:
            reasons.append(f"{label}: superseded by {changed[:2]}")
            continue
        passing.append(record)
    return passing, reasons


def task_accredited(root: Path, task: dict, records: list[dict], tip: str) -> tuple[bool, list[str]]:
    """Task-level accreditation: valid record plus the P0/implementation rules."""
    passing, reasons = valid_evidence(root, task, records, tip)
    if not passing:
        return False, reasons
    if task.get("priority") == "P0" and not any(
            record.get("kind") in {"test", "audit", "ci"} for record in passing):
        return False, ["P0 needs test/audit/ci evidence"]
    if not task.get("implementation"):
        return False, ["VERIFIED without productive implementation reference"]
    return True, []


def scenario_test_exists(root: Path, name: str) -> bool:
    symbol = name.split(".")[-1].strip()
    if not symbol:
        return False
    for base in ("player/src/test", "player/src/androidTest", "app/src/test",
                 "app/src/androidTest", "data/src/test", "michi-link-client/src/test"):
        directory = root / base
        if not directory.exists():
            continue
        for path in directory.rglob("*.kt"):
            try:
                if symbol in path.read_text(encoding="utf-8", errors="ignore"):
                    return True
            except OSError:
                continue
    return False


def verify_remote_ci(root: Path, record: dict, tip: str) -> tuple[bool, str]:
    """Verify a CI record against the real GitHub run, not its JSON claims."""
    run_id = record.get("run_id")
    if not run_id:
        return False, "CI evidence has no run_id"
    try:
        proc = subprocess.run(
            ["gh", "run", "view", str(run_id), "--json", "headSha,conclusion,jobs"],
            cwd=root, text=True, capture_output=True, timeout=60,
        )
    except Exception as exc:  # noqa: BLE001
        return False, f"gh failed: {exc}"
    if proc.returncode != 0:
        return False, f"gh run view failed: {proc.stderr.strip()[:120]}"
    try:
        payload = json.loads(proc.stdout)
    except json.JSONDecodeError:
        return False, "gh returned invalid JSON"
    if payload.get("conclusion") != "success":
        return False, f"run conclusion {payload.get('conclusion')!r}"
    jobs = payload.get("jobs") or []
    if len(jobs) != 9 or any(job.get("conclusion") != "success" for job in jobs):
        return False, f"jobs not 9/9 ({len(jobs)})"
    run_head = payload.get("headSha") or ""
    evidence_sha = record.get("sha") or ""
    if run_head == evidence_sha:
        return True, ""
    if is_ancestor(root, evidence_sha, run_head) and is_ancestor(root, run_head, tip) \
            and docs_only_since(root, evidence_sha, run_head):
        return True, ""
    return False, "run head does not match the evidenced code tree"


def evaluate(root: Path = ROOT, verify_ci: bool = False) -> dict:
    checks: list[dict] = []

    def check(name: str, ok: bool, detail: str = "") -> None:
        checks.append({"name": name, "ok": bool(ok), "detail": detail})

    if not (root / ".git").exists():
        return {"verdict": "ERROR", "code": 30, "checks": [
            {"name": "git_repository", "ok": False, "detail": f"{root} is not a git repository"}]}

    current_branch = branch(root)
    tip = head(root)
    check("authorized_branch", current_branch == BRANCH, f"branch={current_branch!r}")
    check("head_resolved", bool(tip), tip)

    docs = matrices.docs_dir(root)
    backlog_path = docs / "SCI_R3_BACKLOG.json"
    try:
        backlog = matrices.load_backlog(root)
    except Exception as exc:  # noqa: BLE001 - report any malformed state
        return {"verdict": "ERROR", "code": 30, "checks": checks + [
            {"name": "backlog_loadable", "ok": False, "detail": str(exc)}]}
    structural = matrices.validate_backlog(backlog)
    check("backlog_schema", not structural, "; ".join(structural))
    try:
        annex = matrices.parse_annex(root)
        expected_criteria = {row["id"] for row in
                             annex["touch"] + annex["vis"] + annex["mega_wave"]}
        actual_criteria = {entry["id"] for entry in backlog.get("tasks", [])
                           if entry.get("kind") == "criterion"}
        set_errors = []
        missing_ids = sorted(expected_criteria - actual_criteria)
        extra_ids = sorted(actual_criteria - expected_criteria)
        if missing_ids:
            set_errors.append(f"missing {missing_ids[:5]}")
        if extra_ids:
            set_errors.append(f"unexpected {extra_ids[:5]}")
        expected_defects = {f"MW-UI9-{number}" for number in range(11, 21)}
        actual_defects = {entry["id"] for entry in backlog.get("tasks", [])
                          if entry.get("kind") == "defect" and entry["id"].startswith("MW-UI9-")}
        if actual_defects != expected_defects:
            set_errors.append(f"defect set mismatch: {sorted(actual_defects ^ expected_defects)}")
        check("exact_criterion_and_defect_ids", not set_errors, "; ".join(set_errors))
    except Exception as exc:  # noqa: BLE001
        check("exact_criterion_and_defect_ids", False, str(exc))

    try:
        expected_matrix = matrices.render_traceability(backlog, root)
        actual_matrix = (docs / "SCI_ORIGINAL_CRITERIA_TRACEABILITY.md").read_text(encoding="utf-8")
        matrix_ok = expected_matrix.strip() == actual_matrix.strip()
    except Exception as exc:  # noqa: BLE001
        matrix_ok = False
        structural.append(f"traceability render failed: {exc}")
    check("traceability_matches_backlog", matrix_ok,
          "re-run tools/sci_r3_matrices.py render" if not matrix_ok else "")

    tasks = backlog.get("tasks", [])
    by_id = {entry["id"]: entry for entry in tasks}
    criteria = [entry for entry in tasks if entry.get("kind") == "criterion"]
    p0 = [entry for entry in tasks if entry.get("priority") == "P0"]
    open_p0 = [entry["id"] for entry in p0 if entry.get("status") != "VERIFIED"]
    open_p1_defects = [entry["id"] for entry in tasks
                       if entry.get("kind") == "defect" and entry.get("priority") == "P1"
                       and entry.get("status") != "VERIFIED"]
    check("no_open_p0", not open_p0, ", ".join(open_p0))
    check("no_open_p1_defects", not open_p1_defects, ", ".join(open_p1_defects))

    evidence, evidence_errors = load_evidence(docs / "SCI_R3_EVIDENCE.jsonl")
    check("evidence_file", not evidence_errors, "; ".join(evidence_errors))
    evidence_by_task: dict[str, list[dict]] = {}
    evidence_by_id: dict[str, dict] = {}
    for record in evidence:
        evidence_by_task.setdefault(record.get("task_id", ""), []).append(record)
        evidence_by_id[record.get("id", "")] = record

    verified_failures: list[str] = []
    for entry in tasks:
        if entry.get("status") != "VERIFIED":
            continue
        ok, reasons = task_accredited(root, entry, evidence, tip)
        if not ok:
            verified_failures.append(
                f"{entry['id']}: no valid executed evidence ({'; '.join(reasons[:2])})")
    check("verified_tasks_have_valid_evidence", not verified_failures,
          "; ".join(verified_failures[:8]))

    criteria_open = [entry["id"] for entry in criteria if entry.get("status") != "VERIFIED"]
    check("all_170_criteria_verified", not criteria_open,
          f"{len(criteria_open)} open of {len(criteria)}")

    scenario_path = docs / "SCI_R3_ADVERSARIAL_MATRIX.json"
    scenario_errors: list[str] = []
    try:
        scenario_payload = load_json(scenario_path)
        scenarios = scenario_payload.get("scenarios", [])
        minimum = scenario_payload.get("minimum")
        if minimum != 120 or len(scenarios) < 120:
            scenario_errors.append(f"scenario denominator {len(scenarios)}/minimum {minimum}")
        actual_scenario_ids = {row.get("id") for row in scenarios}
        expected_scenario_ids = {f"SCN-{number:03d}" for number in range(1, 121)}
        if actual_scenario_ids != expected_scenario_ids:
            scenario_errors.append(
                f"scenario identity mismatch: missing={sorted(expected_scenario_ids - actual_scenario_ids)[:5]} "
                f"unexpected={sorted(actual_scenario_ids - expected_scenario_ids)[:5]}")
        for row in scenarios:
            for field in ("id", "family", "precondition", "operation", "expected", "status"):
                if not row.get(field):
                    scenario_errors.append(f"{row.get('id')}: missing {field}")
            if row.get("status") == "PASS":
                test = row.get("test") or ""
                if not test:
                    scenario_errors.append(f"{row['id']}: PASS without test")
                elif not test.startswith("AUDIT:") and not scenario_test_exists(root, test):
                    scenario_errors.append(f"{row['id']}: test symbol not found: {test}")
                if not row.get("sha") or not is_ancestor(root, row["sha"], tip):
                    scenario_errors.append(f"{row['id']}: PASS without ancestor sha")
                if row.get("result") != "PASS":
                    scenario_errors.append(f"{row['id']}: PASS status with result {row.get('result')!r}")
                evidence_id = row.get("evidence_id")
                bound = evidence_by_id.get(evidence_id) if evidence_id else None
                if bound is None:
                    scenario_errors.append(f"{row['id']}: PASS without bound evidence")
                else:
                    if bound.get("result") != "PASS":
                        scenario_errors.append(f"{row['id']}: bound evidence is not PASS")
                    if row.get("test") not in (bound.get("tests") or []):
                        scenario_errors.append(f"{row['id']}: test not listed by bound evidence")
                    if bound.get("sha") != row.get("sha"):
                        scenario_errors.append(f"{row['id']}: test SHA differs from evidence SHA")
                    # "AUDIT:" is not a free pass: it must be an independent audit record.
                    if test.startswith("AUDIT:") and bound.get("kind") != "independent_audit":
                        scenario_errors.append(
                            f"{row['id']}: AUDIT scenario needs independent_audit evidence")
        scenarios_open = [row["id"] for row in scenarios if row.get("status") != "PASS"]
    except Exception as exc:  # noqa: BLE001
        scenario_errors.append(str(exc))
        scenarios_open = ["<matrix unreadable>"]
    check("adversarial_matrix_valid", not scenario_errors, "; ".join(scenario_errors[:8]))
    check("adversarial_matrix_complete", not scenarios_open,
          f"{len(scenarios_open)} pending")

    adaptations = backlog.get("adaptations", {})
    classified = adaptations.get("classified") or 0
    records = adaptations.get("records") or []
    denominators = backlog.get("denominators", {})
    adaptation_errors = []
    if classified != len(records):
        adaptation_errors.append(f"classified={classified} but records={len(records)}")
    if adaptations.get("status") != "COMPLETE":
        adaptation_errors.append("classification status is not COMPLETE")
    if adaptations.get("ui9_total") != denominators.get("adaptations_ui9"):
        adaptation_errors.append("UI9 adaptation total is not frozen")
    if adaptations.get("mega_wave_total") != denominators.get("adaptations_mega_wave"):
        adaptation_errors.append("Mega Wave adaptation total is not frozen")
    if not (denominators.get("adaptations_ui9", 0) <= classified
            <= denominators.get("adaptations_ui9", 0) + denominators.get("adaptations_mega_wave", 0)):
        adaptation_errors.append(f"classified={classified} outside the reconciled range")
    allowed_verdicts = {"PRESERVED_IDENTICAL", "SEMANTICALLY_PRESERVED",
                        "COMPATIBLE_EXTENSION", "INTENTIONAL_REPLACEMENT",
                        "FUNCTIONAL_REGRESSION", "DISCONNECTED_IMPLEMENTATION",
                        "UNVERIFIED"}
    for record in records:
        for field in ("path", "original_blob", "integrated_blob", "current_blob",
                      "consumer", "contract", "change", "evidence", "verdict"):
            if not record.get(field):
                adaptation_errors.append(f"{record.get('path', '<unknown>')}: missing {field}")
        if record.get("verdict") not in allowed_verdicts:
            adaptation_errors.append(f"{record.get('path')}: invalid verdict")
        if record.get("verdict") in {"UNVERIFIED", "FUNCTIONAL_REGRESSION",
                                      "DISCONNECTED_IMPLEMENTATION"}:
            adaptation_errors.append(f"{record.get('path')}: unresolved verdict {record.get('verdict')}")
    check("historical_adaptations_reconciled", not adaptation_errors,
          "; ".join(adaptation_errors[:6]))

    audit_evidence = [record for record in evidence
                      if record.get("kind") == "independent_audit"
                      and record.get("result") == "PASS"
                      and is_ancestor(root, record.get("sha") or "", tip)
                      and docs_only_since(root, record.get("sha") or "", tip)]
    check("independent_final_audit", bool(audit_evidence),
          "" if audit_evidence else "no independent audit evidence at a code ancestor")

    ci_evidence = [record for record in evidence
                   if record.get("kind") == "ci"
                   and record.get("jobs_total") == 9 and record.get("jobs_passed") == 9
                   and record.get("result") == "PASS"
                   and is_ancestor(root, record.get("sha") or "", tip)
                   and docs_only_since(root, record.get("sha") or "", tip)]
    ci_remote_verified = False
    ci_remote_error = ""
    if verify_ci and ci_evidence:
        ci_remote_verified, ci_remote_error = verify_remote_ci(root, ci_evidence[-1], tip)
    elif verify_ci:
        ci_remote_error = "no CI evidence to verify"
    check("exact_head_ci_9_of_9", bool(ci_evidence),
          "" if ci_evidence else f"no 9/9 CI evidence for a code ancestor of {tip[:8]}")
    check("remote_ci_matches_evidence", ci_remote_verified,
          "" if ci_remote_verified else (ci_remote_error or "run with --verify-ci for terminal certification"))

    code, dirty = git(root, "status", "--porcelain")
    tracked_dirty = [line for line in dirty.splitlines() if line.strip() and not line.startswith("??")]
    check("worktree_clean", not tracked_dirty, "; ".join(tracked_dirty[:5]))

    state_path = docs / "SCI_R3_EXECUTION_STATE.json"
    state_errors: list[str] = []
    flags: dict = {}
    try:
        state = load_json(state_path)
        flags = state.get("flags", {})
        state_head = state.get("head") or ""
        if state_head and state_head != tip:
            if not (is_ancestor(root, state_head, tip) and docs_only_since(root, state_head, tip)):
                state_errors.append("execution state head is not an evidence-only ancestor of HEAD")
        if state.get("branch") and state.get("branch") != current_branch:
            state_errors.append("execution state branch does not match git branch")
    except Exception as exc:  # noqa: BLE001
        state_errors.append(str(exc))

    # G1 covers every P0 defect, not only the historical MW-UI9 prefix.
    g1 = all(entry.get("status") == "VERIFIED" for entry in tasks
             if entry.get("kind") == "defect" and entry.get("priority") == "P0")
    g2 = not criteria_open and not adaptation_errors
    g3 = not scenarios_open and not open_p0 and not tracked_dirty
    open_tasks = [entry["id"] for entry in tasks if entry.get("status") != "VERIFIED"]
    release_evidence = [record for record in evidence
                        if record.get("kind") == "release_gate"
                        and record.get("result") == "PASS"
                        and record.get("licenses") is True and record.get("sbom") is True
                        and record.get("signing") is True and record.get("distribution") is True
                        and is_ancestor(root, record.get("sha") or "", tip)]
    # Physical certification is never inferred from software evidence, and a
    # flag written by hand is not sufficient: it needs a physical record bound
    # to an ancestor commit. Sources: SCI_INTEGRATION_MATRIX.md ("Physical
    # certification: pending; no H20/D5 claim") and SCI_R3_KILLCRITIC_FINDINGS.md.
    physical_flag = str(flags.get("PHYSICAL_CERTIFICATION") or "PENDING").upper() in {
        "PASS", "GO", "VERIFIED", "CERTIFIED"}
    physical_evidence = [record for record in evidence
                         if record.get("kind") == "physical_certification"
                         and record.get("result") == "PASS"
                         and record.get("device")
                         and is_ancestor(root, record.get("sha") or "", tip)]
    physical_ok = physical_flag and bool(physical_evidence)
    check("physical_certification_evidence", not physical_flag or bool(physical_evidence),
          "flag declared without a physical_certification record")

    local_ready = (g1 and g2 and g3 and not open_tasks
                   and not evidence_errors and not state_errors and not structural
                   and matrix_ok and not open_p1_defects and bool(audit_evidence))
    software_ready = local_ready and ci_remote_verified
    # False completion claims are detected against prerequisites only, never
    # against the flag being derived (that would be circular).
    prerequisites = {
        "G1_TERMINAL_CONTRACT_VERIFIED": g1,
        "G2_SEMANTIC_CERTIFICATION_VERIFIED": g2,
        "G3_TERMINAL_RELEASE_GATE_VERIFIED": g3,
        "SCI_SOFTWARE_INTEGRATION_COMPLETE": software_ready,
        "SCI_INTEGRATION_COMPLETE": software_ready and physical_ok,
        "RELEASE_GO": software_ready and physical_ok and bool(release_evidence),
        "SCI_R3_COMPLETE": software_ready,
    }
    false_claims = [name for name in COMPLETION_FLAGS
                    if flags.get(name) is True and not prerequisites[name]]
    terminal = software_ready and not false_claims
    integration = terminal and physical_ok
    release = integration and bool(release_evidence)
    check("no_false_completion_claims", not false_claims, ", ".join(false_claims))
    check("state_matches_git", not state_errors, "; ".join(state_errors))

    hard_failures = [item for item in checks if not item["ok"] and item["name"] in {
        "authorized_branch", "head_resolved", "backlog_schema", "traceability_matches_backlog",
        "evidence_file", "verified_tasks_have_valid_evidence", "adversarial_matrix_valid",
        "no_false_completion_claims", "state_matches_git",
        "exact_criterion_and_defect_ids"}]
    # A valid certificate cannot coexist with an integrity failure.
    if hard_failures:
        terminal = integration = release = False

    computed = {
        "G1_TERMINAL_CONTRACT_VERIFIED": g1,
        "G2_SEMANTIC_CERTIFICATION_VERIFIED": g2,
        "G3_TERMINAL_RELEASE_GATE_VERIFIED": g3,
        "SCI_SOFTWARE_INTEGRATION_COMPLETE": terminal,
        "SCI_INTEGRATION_COMPLETE": integration,
        "RELEASE_GO": release,
        "SCI_R3_COMPLETE": terminal,
    }
    if not local_ready:
        phase = "LOCAL_WORK_PENDING"
    elif not ci_evidence:
        phase = "READY_FOR_REMOTE_VERIFICATION"
    elif not ci_remote_verified:
        phase = "REMOTE_CI_PENDING"
    else:
        phase = "COMPLETE"

    tasks_by_id = by_id
    def dependencies_ready(entry: dict) -> bool:
        for dependency in entry.get("dependencies", []):
            target = tasks_by_id.get(dependency)
            if target is None or target.get("status") != "VERIFIED":
                return False
        return True

    eligible = [entry for entry in tasks
                if entry.get("status") in EXECUTABLE_STATUSES and dependencies_ready(entry)]
    eligible.sort(key=lambda entry: (0 if entry.get("priority") == "P0" else 1,
                                     0 if entry.get("kind") == "defect" else 1, entry["id"]))
    next_task = eligible[0]["id"] if eligible else None

    if false_claims or hard_failures:
        verdict, code = "ERROR", 30
    elif terminal and not false_claims:
        verdict, code = "COMPLETE", 0
    elif next_task is None:
        verdict, code = "BLOCKED", 20
    else:
        verdict, code = "CONTINUE", 10

    return {
        "verdict": verdict,
        "code": code,
        "phase": phase,
        "head": tip,
        "branch": current_branch,
        "computed_flags": computed,
        "counts": {
            "tasks": len(tasks),
            "criteria": len(criteria),
            "criteria_open": len(criteria_open),
            "open_p0": len(open_p0),
            "scenarios": len(scenarios) if 'scenarios' in locals() else 0,
            "scenarios_open": len(scenarios_open),
            "adaptations_classified": classified,
            "evidence_records": len(evidence),
        },
        "next_task": next_task,
        "checks": checks,
    }


def record_state(result: dict, root: Path = ROOT) -> None:
    docs = matrices.docs_dir(root)
    state_path = docs / "SCI_R3_EXECUTION_STATE.json"
    try:
        state = load_json(state_path)
    except Exception:  # noqa: BLE001
        state = {}
    state.setdefault("sprint", "SCI-R3")
    state["iteration"] = int(state.get("iteration") or 0)
    state["updated_at"] = now()
    state["head"] = result.get("head")
    state["branch"] = result.get("branch")
    state["gate"] = {
        "verdict": result["verdict"],
        "code": result["code"],
        "computed_at": now(),
        "counts": result.get("counts", {}),
    }
    state.setdefault("flags", {})
    for name, value in result.get("computed_flags", {}).items():
        state["flags"][name] = value
    state["flags"].setdefault("PHYSICAL_CERTIFICATION", "PENDING")
    state["next_task"] = result.get("next_task")
    temp = state_path.with_suffix(".tmp")
    temp.write_text(json.dumps(state, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    temp.replace(state_path)


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root", default=str(ROOT))
    parser.add_argument("--json", action="store_true", help="print the full machine report")
    parser.add_argument("--verify-ci", action="store_true",
                        help="verify the CI run through gh before terminal certification")
    parser.add_argument("--record-state", action="store_true",
                        help="persist the computed verdict into SCI_R3_EXECUTION_STATE.json")
    args = parser.parse_args()
    root = Path(args.root).resolve()
    result = evaluate(root, verify_ci=args.verify_ci)
    if args.record_state:
        record_state(result, root)
    if args.json:
        print(json.dumps(result, ensure_ascii=False, indent=2))
    else:
        counts = result.get("counts", {})
        print(f"SCI-R3 gate: {result['verdict']} ({result['code']}) head={result.get('head', '')[:8]}")
        print(f"criteria open: {counts.get('criteria_open')}/{counts.get('criteria')} | "
              f"open P0: {counts.get('open_p0')} | scenarios open: "
              f"{counts.get('scenarios_open')}/{counts.get('scenarios')} | "
              f"adaptations: {counts.get('adaptations_classified')}")
        print(f"next task: {result.get('next_task')}")
        for item in result["checks"]:
            if not item["ok"]:
                print(f"FAIL {item['name']}: {item['detail']}")
    return result["code"]


if __name__ == "__main__":
    sys.exit(main())
