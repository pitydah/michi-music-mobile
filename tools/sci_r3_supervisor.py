#!/usr/bin/env python3
"""External SCI-R3 supervisor (LOOP-hardened).

Persistent, resumable execution.  The model's prose and OpenCode's exit code are
never a verdict: only the terminal gate and durable evidence decide.

Exit codes: 0 COMPLETE, 10 CONTINUE/limit, 20 BLOCKED, 30 ERROR, 3 lock held,
11 PAUSED_PERMISSION, 130 interrupted.

Non-interactive approvals
-------------------------
`opencode run` cannot answer an `ask` rule: it auto-rejects.  Two independent
mechanisms exist, and neither is enabled by default:

* the project config `.opencode/opencode.jsonc` grants a narrow allow-list for
  read-only, build, git-local and test commands;
* `--approve-noninteractive` adds `--auto` to the child process, which approves
  everything that is not explicitly denied.

`--auto` is never inherited silently: it must be requested per invocation and the
effective mode is written to the live state and the iteration log.
"""

from __future__ import annotations

import argparse
import fcntl
import json
import os
import signal
import subprocess
import sys
import time
from datetime import datetime, timezone
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import sci_r3_matrices as matrices  # noqa: E402
import sci_r3_terminal_gate as gate  # noqa: E402

DEFAULT_MODEL = "deepseek/deepseek-flash"
DEFAULT_AGENT = "build"
LOCK_NAME = "supervisor.lock"
NESTED_ENV = "SCI_R3_SUPERVISOR_ACTIVE"
EXECUTABLE = {"PENDING", "IN_PROGRESS", "IMPLEMENTED", "VERIFYING", "REOPENED"}
# Default locations already present on this machine; only exported to the child
# when the directory exists.
DEFAULT_JAVA_HOME = "/home/cristian/.gradle/jdks/jetbrains_s_r_o_-21-amd64-linux.2"
DEFAULT_ANDROID_HOME = "/home/cristian/Android/Sdk"


def now() -> str:
    return datetime.now(timezone.utc).replace(microsecond=0).isoformat()


def docs(root: Path) -> Path:
    return matrices.docs_dir(root)


def live_dir(root: Path, create: bool = True) -> Path:
    path = root / ".sci-r3"
    if create:
        path.mkdir(parents=True, exist_ok=True)
    return path


def live_state_path(root: Path) -> Path:
    return live_dir(root) / "state.json"


def read_json(path: Path, default: dict | None = None) -> dict:
    try:
        return json.loads(path.read_text(encoding="utf-8"))
    except Exception:  # noqa: BLE001
        return dict(default or {})


def write_json_atomic(path: Path, payload: dict) -> None:
    temp = path.with_suffix(path.suffix + ".tmp")
    temp.write_text(json.dumps(payload, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    temp.replace(path)


def acquire_lock(root: Path) -> tuple[Path, int]:
    """Advisory exclusive lock held by an open descriptor.

    `flock` is released by the kernel when the process dies, so there is no
    stale-PID heuristic and therefore no race that can delete a live lock.
    The file keeps the last owner's pid for diagnostics only.
    """
    lock = live_dir(root) / LOCK_NAME
    fd = os.open(lock, os.O_CREAT | os.O_RDWR, 0o600)
    try:
        fcntl.flock(fd, fcntl.LOCK_EX | fcntl.LOCK_NB)
    except OSError:
        os.close(fd)
        raise SystemExit(3)
    os.ftruncate(fd, 0)
    os.write(fd, json.dumps({"pid": os.getpid(), "started_at": now()}).encode())
    os.fsync(fd)
    return lock, fd


def release_lock(lock: Path, fd: int) -> None:
    try:
        os.ftruncate(fd, 0)
    except OSError:
        pass
    finally:
        try:
            fcntl.flock(fd, fcntl.LOCK_UN)
        finally:
            os.close(fd)


def load_backlog(root: Path) -> dict:
    return matrices.load_backlog(root)


def dependencies_ready(entry: dict, by_id: dict[str, dict]) -> bool:
    return all(by_id.get(dep, {}).get("status") == "VERIFIED"
               for dep in entry.get("dependencies", []))


def matrix_payload(root: Path) -> dict:
    return read_json(docs(root) / "SCI_R3_ADVERSARIAL_MATRIX.json")


def matrix_structurally_incomplete(payload: dict) -> bool:
    """The matrix denominator/identity, not the scenario verdicts."""
    rows = payload.get("scenarios", [])
    minimum = payload.get("minimum")
    if minimum != 120 or len(rows) < 120:
        return True
    expected = {f"SCN-{number:03d}" for number in range(1, 121)}
    return {row.get("id") for row in rows} != expected


def select_batch(root: Path, backlog: dict, avoid: set[str], lane: str) -> list[dict]:
    """Return the next coherent batch.

    Two sets are kept apart on purpose:

    * global pending  — every unfinished obligation, independent of `avoid`;
    * eligible        — the subset that is executable and not temporarily avoided.

    Terminal work (INF-05/06/07) is selected by its own unmet contract instead of
    by the accidental emptiness of a filtered list.
    """
    tasks = backlog.get("tasks", [])
    by_id = {entry["id"]: entry for entry in tasks}
    criteria = [entry for entry in tasks
                if entry.get("kind") == "criterion" and entry.get("status") in EXECUTABLE
                and entry["id"] not in avoid and dependencies_ready(entry, by_id)]
    defects = [entry for entry in tasks
               if entry.get("kind") == "defect"
               and entry.get("priority") in {"P0", "P1"}
               and entry.get("status") in EXECUTABLE and entry["id"] not in avoid
               and dependencies_ready(entry, by_id)]
    infrastructural = [entry for entry in tasks
                       if entry.get("kind") == "infrastructure"
                       and entry["id"] not in {"INF-05", "INF-06", "INF-07"}
                       and entry.get("status") in EXECUTABLE and entry["id"] not in avoid
                       and dependencies_ready(entry, by_id)]

    payload = matrix_payload(root)
    scenarios = payload.get("scenarios", [])
    global_pending_scenarios = [row for row in scenarios if row.get("status") != "PASS"]
    eligible_scenarios = [row for row in global_pending_scenarios if row.get("id") not in avoid]
    eligible_scenarios.sort(key=lambda row: (row.get("family", ""), row["id"]))

    adaptations = backlog.get("adaptations", {})
    adaptations_pending = adaptations.get("status") != "COMPLETE"
    matrix_pending = matrix_structurally_incomplete(payload)
    criteria_pending = any(entry.get("status") != "VERIFIED"
                           for entry in tasks if entry.get("kind") == "criterion")

    terminal: list[dict] = []
    if matrix_pending and "INF-05" not in avoid:
        terminal.append(by_id["INF-05"])
    if adaptations_pending and "INF-06" not in avoid:
        terminal.append(by_id["INF-06"])
    if not criteria_pending and not global_pending_scenarios and not adaptations_pending \
            and "INF-07" not in avoid and by_id["INF-07"].get("status") in EXECUTABLE:
        terminal.append(by_id["INF-07"])

    if defects:
        return defects[:2]

    if lane == "infrastructure":
        if terminal:
            return terminal[:2]
        if infrastructural:
            return infrastructural[:2]

    if lane == "scenario" and eligible_scenarios:
        return [{"id": row["id"], "kind": "scenario", "priority": "P1",
                 "contract": f"{row['precondition']} → {row['operation']} → {row['expected']}",
                 "next_action": "Ejecutar la prueba real, registrar resultado y vincular evidencia."}
                for row in eligible_scenarios[:15]]

    if criteria:
        # Group by weight block to reuse shared implementation and test evidence.
        criteria.sort(key=lambda entry: (0 if entry.get("priority") == "P0" else 1,
                                         entry.get("weight_block", ""), entry["id"]))
        block = criteria[0].get("weight_block")
        same = [entry for entry in criteria if entry.get("weight_block") == block][:12]
        return same

    # No criterion work left in this lane: terminal obligations stay reachable
    # even when the scenario/criteria adapters are empty.
    if terminal:
        return terminal[:2]
    if eligible_scenarios:
        return [{"id": row["id"], "kind": "scenario", "priority": "P1",
                 "contract": f"{row['precondition']} → {row['operation']} → {row['expected']}",
                 "next_action": "Ejecutar la prueba real, registrar resultado y vincular evidencia."}
                for row in eligible_scenarios[:15]]
    if infrastructural:
        return infrastructural[:2]
    return []


def build_prompt(root: Path, batch: list[dict], strategy: str) -> str:
    listed = "\n".join(
        f"- {item['id']} ({item.get('kind')}, {item.get('priority', 'P1')}): {item.get('contract', '')}\n"
        f"  Siguiente acción: {item.get('next_action', '')}"
        for item in batch
    )
    return f"""Recupera SCI-R3 desde el estado persistente. Verifica el gate terminal. \
Si no está completo, ejecuta este lote coherente, compruébalo adversarialmente, \
persiste evidencia individual y continúa. No declares finalización mientras queden \
obligaciones software pendientes. No reinicies el plan. No abras otro sprint.

Repositorio: {root}
Lee primero:
- docs/development/super-cross-integration/SCI_R3_MASTER_MANDATE.md
- docs/development/super-cross-integration/SCI_R3_EXECUTION_STATE.json
- docs/development/super-cross-integration/SCI_R3_BACKLOG.json
- docs/development/super-cross-integration/SCI_R3_EVIDENCE.jsonl

Lote seleccionado ({len(batch)}):
{listed}

Estrategia de esta iteración: {strategy}

Reglas obligatorias:
- IMPLEMENTED no es VERIFIED. Un PASS genérico no verifica un criterio ni un escenario.
- Toda evidencia VERIFIED debe incluir comando, resultado, SHA ancestro de HEAD, rutas productivas existentes y el consumidor alcanzable.
- Los escenarios PASS necesitan `evidence_id` y el nombre exacto en `tests` de esa evidencia.
- Si modificas una ruta después de una evidencia, esa evidencia queda invalidada; reabre solo los afectados.
- No reduzcas denominadores. No inventes resultados. BLOCKED_EXTERNAL no es VERIFIED.
- No toques master, no crees otra rama/PR, no hagas force-push ni releases.
- Al terminar, actualiza backlog, evidencia y checkpoint; re-renderiza con \
`python3 tools/sci_r3_matrices.py render` y ejecuta el gate. Si hay cambios productivos, \
commitéalos con un mensaje convencional antes de continuar.
- Continúa con el siguiente lote realizable; no emitas un informe final como sustituto.
"""


def _task_evidence(root: Path, task: dict, records: list[dict], tip: str) -> bool:
    ok, _ = gate.task_accredited(root, task, records, tip)
    return ok


def reconcile_invalidations(root: Path, backlog: dict, tip: str, write: bool = True) -> list[str]:
    evidence_path = docs(root) / "SCI_R3_EVIDENCE.jsonl"
    records = [json.loads(line) for line in evidence_path.read_text(encoding="utf-8").splitlines()
               if line.strip()] if evidence_path.exists() else []
    reopened = []
    for task in backlog.get("tasks", []):
        if task.get("status") != "VERIFIED":
            continue
        # Every record must reach the resolver: a shared record's task_id names
        # another task, so filtering by this task's id would hide valid coverage.
        if _task_evidence(root, task, records, tip):
            continue
        task["status"] = "REOPENED"
        task["attempts"] = int(task.get("attempts") or 0) + 1
        task["reopen_reason"] = "Evidencia invalidada por cambio posterior o ausente"
        task["next_action"] = "Reejecutar la prueba real y registrar evidencia en el HEAD vigente."
        reopened.append(task["id"])
    if reopened and write:
        (docs(root) / "SCI_R3_BACKLOG.json").write_text(
            json.dumps(backlog, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        (docs(root) / "SCI_ORIGINAL_CRITERIA_TRACEABILITY.md").write_text(
            matrices.render_traceability(backlog, root), encoding="utf-8")
    return reopened


STATUS_RANK = {"PENDING": 0, "REOPENED": 1, "IN_PROGRESS": 2,
               "IMPLEMENTED": 3, "VERIFYING": 4, "VERIFIED": 5}


def semantic_fingerprint(root: Path) -> dict:
    """Substantive progress only.

    Counts as progress: a validated new record (executed, PASS, ancestor sha,
    existing paths), a task moving up the status ladder, a scenario reaching
    PASS, or new reconciliation work. Does not count: HEAD movement, documents,
    duplicated records (same task/kind/command/sha), or an id-only change.
    """
    backlog = load_backlog(root)
    tasks = backlog.get("tasks", [])
    verified = {entry["id"] for entry in tasks if entry.get("status") == "VERIFIED"}
    reopened = {entry["id"] for entry in tasks if entry.get("status") == "REOPENED"}
    statuses = {entry["id"]: STATUS_RANK.get(entry.get("status"), 0) for entry in tasks}
    matrix = read_json(docs(root) / "SCI_R3_ADVERSARIAL_MATRIX.json")
    scenarios = {row["id"] for row in matrix.get("scenarios", []) if row.get("status") == "PASS"}
    adaptations = backlog.get("adaptations", {})

    evidence_path = docs(root) / "SCI_R3_EVIDENCE.jsonl"
    executed: set[tuple] = set()
    if evidence_path.exists():
        tip = gate.head(root)
        for line in evidence_path.read_text(encoding="utf-8").splitlines():
            if not line.strip():
                continue
            try:
                record = json.loads(line)
            except json.JSONDecodeError:
                continue
            if record.get("result") != "PASS" or record.get("exit_code") not in (None, 0):
                continue
            if not record.get("command"):
                continue
            if not gate.is_ancestor(root, record.get("sha") or "", tip):
                continue
            paths = record.get("paths") or []
            if any(path and not (root / path).exists() for path in paths):
                continue
            executed.add((record.get("task_id"), record.get("kind"),
                          (record.get("command") or "").strip()))

    return {
        "verified": verified,
        "reopened": reopened,
        "statuses": statuses,
        "scenarios": scenarios,
        "adaptations_classified": int(adaptations.get("classified") or 0),
        "adaptations_semantic": int(adaptations.get("semantic_verified") or 0),
        "criteria_verified": len([entry for entry in tasks
                                  if entry.get("kind") == "criterion"
                                  and entry.get("status") == "VERIFIED"]),
        "defects_verified": len([entry for entry in tasks
                                 if entry.get("kind") == "defect"
                                 and entry.get("status") == "VERIFIED"]),
        "evidence_signatures": executed,
    }


def strategy_for(strikes: int) -> str:
    return {
        0: "ejecución directa y prueba dirigida",
        1: "reducir el caso de reproducción y revisar el consumidor productivo",
        2: "auditoría read-only independiente y comparación con el contrato original",
        3: "dividir el lote y resolver primero la dependencia más pequeña",
    }.get(strikes, "posponer esta tarea y continuar con un lote independiente")


CONSOLIDATE_FILES = (
    "docs/development/super-cross-integration/SCI_R3_EXECUTION_STATE.json",
    "docs/development/super-cross-integration/SCI_R3_CHECKPOINT.md",
    "docs/development/super-cross-integration/SCI_R3_BACKLOG.json",
    "docs/development/super-cross-integration/SCI_R3_EVIDENCE.jsonl",
    "docs/development/super-cross-integration/SCI_ORIGINAL_CRITERIA_TRACEABILITY.md",
    "docs/development/super-cross-integration/SCI_R3_ADVERSARIAL_MATRIX.json",
)


def consolidate(root: Path, live: dict, result: dict, batch: list[dict]) -> None:
    """Persist a semantic checkpoint and commit only the sprint's own files.

    Staging the whole documentation directory would commit unrelated work; the
    explicit list keeps the user's index and edits intact.
    """
    docs_dir = docs(root)
    state = read_json(docs_dir / "SCI_R3_EXECUTION_STATE.json")
    state.update({
        "iteration": live.get("iteration", 0),
        "updated_at": now(),
        "head": result.get("head"),
        "gate_head": result.get("head"),
        "branch": result.get("branch"),
        "active_task": batch[0]["id"] if batch else None,
        "last_result": live.get("last_result", ""),
        "next_task": result.get("next_task"),
        "stagnation": live.get("stagnation", {}),
        "avoided_tasks": sorted(live.get("avoided", [])),
        "task_strikes": live.get("task_strikes", {}),
        "gate": {"verdict": result["verdict"], "code": result["code"],
                 "computed_at": now(), "counts": result.get("counts", {})},
        "flags": {**state.get("flags", {}), **result.get("computed_flags", {})},
    })
    write_json_atomic(docs_dir / "SCI_R3_EXECUTION_STATE.json", state)
    checkpoint = docs_dir / "SCI_R3_CHECKPOINT.md"
    checkpoint.write_text(
        "# SCI-R3 checkpoint\n\n"
        f"- Updated: {now()}\n"
        f"- HEAD (gate snapshot): `{result.get('head')}`\n"
        f"- Branch: `{result.get('branch')}`\n"
        f"- Gate: **{result.get('verdict')}** ({result.get('code')})\n"
        f"- Active batch: {', '.join(item['id'] for item in batch) or 'none'}\n"
        f"- Criteria open: {result.get('counts', {}).get('criteria_open')}"
        f"/{result.get('counts', {}).get('criteria')}\n"
        f"- Open P0: {result.get('counts', {}).get('open_p0')}\n"
        f"- Scenarios open: {result.get('counts', {}).get('scenarios_open')}"
        f"/{result.get('counts', {}).get('scenarios')}\n"
        f"- Adaptations classified: {result.get('counts', {}).get('adaptations_classified')}\n"
        f"- Last result: {live.get('last_result', '')}\n\n"
        "Derived projection of the backlog and the gate, not a second plan.\n"
        "Resume with the mandate and the terminal gate.\n",
        encoding="utf-8",
    )
    present = [path for path in CONSOLIDATE_FILES if (root / path).exists()]
    code, _ = gate.git(root, "add", "--", *present)
    if code != 0:
        return
    code, diff = gate.git(root, "diff", "--cached", "--name-only", "--", *present)
    if code != 0 or not diff.strip():
        return
    gate.git(root, "commit", "-m",
             f"chore(sci): checkpoint after {', '.join(item['id'] for item in batch[:3]) or 'gate'}",
             "--", *present)


def run_child(command: list[str], log_path: Path, timeout: float, stop: dict, root: Path,
              env: dict | None = None) -> tuple[int, bool, bool]:
    """Run the child and enforce the effective timeout.

    Returns (exit_code, interrupted, timed_out). The timeout passed here is
    already the smallest applicable limit (iteration timeout vs remaining
    invocation budget).
    """
    log_path.parent.mkdir(parents=True, exist_ok=True)
    with log_path.open("w", encoding="utf-8") as log:
        log.write(f"$ {' '.join(command)}\n\n")
        log.flush()
        proc = subprocess.Popen(command, cwd=str(root), stdout=log, stderr=subprocess.STDOUT,
                                text=True, env=env or child_env(), start_new_session=True)
        started = time.monotonic()
        while True:
            code = proc.poll()
            if code is not None:
                return code, False, False
            if stop.get("requested"):
                terminate_group(proc)
                return -signal.SIGINT, True, False
            if timeout and time.monotonic() - started > timeout:
                terminate_group(proc)
                return -signal.SIGTERM, False, True
            time.sleep(1)


def terminate_group(proc: subprocess.Popen) -> None:
    """Terminate the process group this supervisor created and reap it."""
    try:
        os.killpg(os.getpgid(proc.pid), signal.SIGTERM)
        proc.wait(timeout=20)
    except Exception:  # noqa: BLE001
        try:
            os.killpg(os.getpgid(proc.pid), signal.SIGKILL)
        except Exception:  # noqa: BLE001
            proc.kill()
    try:
        proc.wait(timeout=20)
    except Exception:  # noqa: BLE001
        pass


ANSI = __import__("re").compile(r"\x1b\[[0-9;]*m")


def log_permission_denied(log_path: Path) -> bool:
    """True when the child hit an approval it could not answer.

    Only lines that OpenCode itself emits count: a transcript that merely
    quotes these strings (tests, source files) must not trigger a pause.
    """
    try:
        text = log_path.read_text(encoding="utf-8", errors="ignore")
    except OSError:
        return False
    for line in text.splitlines():
        clean = ANSI.sub("", line).strip()
        if clean.startswith("! permission requested:") and "auto-rejecting" in clean:
            return True
        if clean.startswith("Error: This non-interactive run cannot ask the user for permission"):
            return True
        if clean.startswith('{"error":{"type":"permission.rejected"'):
            return True
    return False


def child_env(extra: dict | None = None) -> dict:
    env = dict(os.environ)
    env[NESTED_ENV] = "1"
    for key, value in (extra or {}).items():
        if value:
            env[key] = value
    return env


def load_live(root: Path) -> dict:
    state = read_json(live_dir(root, create=False) / "state.json")
    if not state:
        durable = read_json(docs(root) / "SCI_R3_EXECUTION_STATE.json")
        state = {
            "iteration": int(durable.get("iteration") or 0),
            "task_strikes": {},
            "avoided": [],
            "lane": "defect",
            "last_result": durable.get("last_result", ""),
        }
    state.setdefault("task_strikes", {})
    state.setdefault("avoided", [])
    state.setdefault("lane", "defect")
    return state


def lock_is_held(root: Path) -> bool:
    """Read-only lock probe used by --dry-run (never creates or deletes)."""
    path = root / ".sci-r3" / LOCK_NAME
    if not path.exists():
        return False
    try:
        fd = os.open(path, os.O_RDONLY)
    except OSError:
        return False
    try:
        fcntl.flock(fd, fcntl.LOCK_EX | fcntl.LOCK_NB)
        fcntl.flock(fd, fcntl.LOCK_UN)
        return False
    except OSError:
        return True
    finally:
        os.close(fd)


def git_capture(root: Path, *args: str) -> tuple[int, str]:
    proc = subprocess.run(["git", *args], cwd=root, text=True, capture_output=True)
    return proc.returncode, (proc.stdout + proc.stderr).strip()


PROTECTED_BRANCHES = {"master", "main"}


def publish_guard(root: Path, branch: str, remote: str, expect_repo: str) -> tuple[bool, str]:
    """Publishing is restricted to a non-protected branch with a real upstream."""
    if not branch:
        return False, "no current branch"
    if branch in PROTECTED_BRANCHES:
        return False, f"protected branch {branch}"
    code, url = git_capture(root, "remote", "get-url", remote)
    if code != 0:
        return False, f"remote {remote!r} not configured"
    if expect_repo and expect_repo not in url:
        return False, f"remote is not {expect_repo}"
    code, _ = git_capture(root, "rev-parse", "--abbrev-ref", "--symbolic-full-name",
                          f"{remote}/{branch}")
    if code != 0:
        return False, "branch has no upstream on the remote"
    code, _ = git_capture(root, "merge-base", "--is-ancestor", f"{remote}/{branch}", "HEAD")
    if code != 0:
        return False, "HEAD is not a descendant of the remote branch (would need force)"
    return True, ""


def ci_state(result: dict) -> tuple[str, str]:
    """Classify the remote CI situation from the gate's own check detail."""
    for item in result.get("checks", []):
        if item.get("name") != "remote_ci_matches_evidence":
            continue
        detail = item.get("detail") or ""
        if "run conclusion" in detail or "jobs not 9/9" in detail:
            return "failed", detail
        if "no CI evidence" in detail:
            return "missing", detail
        if "head does not match" in detail:
            return "stale", detail
        if "gh" in detail:
            return "unavailable", detail
        return "pending", detail
    return "unknown", ""


def write_iteration_meta(root: Path, number: int, payload: dict) -> None:
    path = live_dir(root) / "logs" / f"iteration-{number:04d}.meta.json"
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(payload, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root", default=str(Path(__file__).resolve().parents[1]))
    parser.add_argument("--model", default=DEFAULT_MODEL)
    parser.add_argument("--agent", default=DEFAULT_AGENT,
                        help="executor agent passed to `opencode run --agent`")
    parser.add_argument("--opencode-bin", default="opencode")
    parser.add_argument("--approve-noninteractive", action="store_true",
                        help="add `--auto` to the child; approves everything not denied")
    parser.add_argument("--allow-publish", action="store_true",
                        help="authorize a normal `git push` of the current branch to its upstream")
    parser.add_argument("--publish-remote", default="origin")
    parser.add_argument("--expect-repo", default="",
                        help="substring the remote URL must contain when publishing")
    parser.add_argument("--max-iterations", type=int, default=0,
                        help="iterations started by THIS invocation (0 = unlimited)")
    parser.add_argument("--max-hours", type=float, default=0.0)
    parser.add_argument("--task-max-strikes", type=int, default=4)
    parser.add_argument("--ci-retry-seconds", type=int, default=60)
    parser.add_argument("--ci-retry-attempts", type=int, default=3)
    parser.add_argument("--iteration-timeout", type=float, default=14400.0)
    parser.add_argument("--java-home", default=DEFAULT_JAVA_HOME)
    parser.add_argument("--android-home", default=DEFAULT_ANDROID_HOME)
    parser.add_argument("--dry-run", action="store_true")
    parser.add_argument("--allow-nested", action="store_true")
    args = parser.parse_args()

    root = Path(args.root).resolve()
    if os.environ.get(NESTED_ENV) and not args.allow_nested:
        print("refusing recursive supervisor launch inside a supervised run")
        return 30

    if args.dry_run:
        if lock_is_held(root):
            return 3
        lock = fd = None
    else:
        lock, fd = acquire_lock(root)

    stop = {"requested": False}

    def handle(_signum, _frame):
        stop["requested"] = True

    signal.signal(signal.SIGINT, handle)
    signal.signal(signal.SIGTERM, handle)

    child_extra = {}
    for key, value in (("JAVA_HOME", args.java_home), ("ANDROID_HOME", args.android_home)):
        if value and Path(value).is_dir():
            child_extra[key] = value

    try:
        live = load_live(root)
        started = time.monotonic()
        run_iterations = int(live.get("run_iterations") or 0)
        live["run_iterations"] = run_iterations
        if not args.dry_run:
            live["mode"] = {"approve_noninteractive": bool(args.approve_noninteractive),
                            "agent": args.agent, "model": args.model}

        while True:
            if stop["requested"]:
                live["last_result"] = "PAUSED: supervisor interrupted"
                if not args.dry_run:
                    write_json_atomic(live_state_path(root), live)
                return 130

            backlog = load_backlog(root)
            tip = gate.head(root)
            reopened = reconcile_invalidations(root, backlog, tip, write=not args.dry_run)
            if reopened:
                live["last_result"] = f"REOPENED: {', '.join(reopened[:6])}"
                if args.dry_run:
                    print(f"would_reopen={','.join(reopened)}")
                else:
                    backlog = load_backlog(root)

            result = gate.evaluate(root)
            if result["verdict"] == "ERROR" and not args.dry_run:
                gate.record_state(result, root)
                retry = gate.evaluate(root)
                if retry["verdict"] != "ERROR":
                    result = retry
            if result["verdict"] == "ERROR":
                live["last_result"] = "ERROR: integrity failure at the terminal gate"
                if not args.dry_run:
                    write_json_atomic(live_state_path(root), live)
                    consolidate(root, live, result, [])
                else:
                    print(f"gate=ERROR batch=- reopen={','.join(reopened)}")
                return 30

            if result["verdict"] == "COMPLETE":
                live["last_result"] = "COMPLETE certified by the local gate"
                if not args.dry_run:
                    write_json_atomic(live_state_path(root), live)
                    consolidate(root, live, result, [])
                print(f"gate=COMPLETE batch=-")
                return 0

            phase = result.get("phase")
            if phase == "READY_FOR_REMOTE_VERIFICATION" and not args.dry_run:
                # A valid local candidate exists but no CI record does.
                if not args.allow_publish:
                    live["last_result"] = (
                        "PAUSED_EXTERNAL: local candidate ready without CI evidence; "
                        "publishing is not authorized for this invocation")
                    write_json_atomic(live_state_path(root), live)
                    consolidate(root, live, result, [])
                    print("PAUSED_EXTERNAL: candidate not published")
                    return 20
                branch = gate.branch(root)
                allowed, reason = publish_guard(root, branch, args.publish_remote,
                                                args.expect_repo)
                if not allowed:
                    live["last_result"] = f"PAUSED_EXTERNAL: publish refused ({reason})"
                    write_json_atomic(live_state_path(root), live)
                    consolidate(root, live, result, [])
                    print(f"PAUSED_EXTERNAL: {reason}")
                    return 20
                code, out = git_capture(root, "push", args.publish_remote, branch)
                if code != 0:
                    live["last_result"] = f"PAUSED_EXTERNAL: git push failed: {out[:200]}"
                    write_json_atomic(live_state_path(root), live)
                    consolidate(root, live, result, [])
                    print("PAUSED_EXTERNAL: push failed")
                    return 20
                live["published_head"] = gate.head(root)
                live["last_result"] = (f"PUBLISHED {branch} to {args.publish_remote}; "
                                       f"waiting for CI")
                write_json_atomic(live_state_path(root), live)
                write_iteration_meta(root, live.get("iteration") or 0, {
                    "event": "publish", "branch": branch, "remote": args.publish_remote,
                    "head": live["published_head"], "output": out[:400],
                })
                time.sleep(max(1, min(30, args.ci_retry_seconds)))
                continue

            if phase == "REMOTE_CI_PENDING" and not args.dry_run:
                state, detail = ci_state(gate.evaluate(root, verify_ci=True))
                if state == "failed":
                    live["ci_failures"] = int(live.get("ci_failures") or 0) + 1
                    live["last_result"] = f"CI_FAILED: {detail}; returning to development"
                    write_json_atomic(live_state_path(root), live)
                    if live["ci_failures"] >= args.ci_retry_attempts:
                        consolidate(root, live, result, [])
                        print(f"BLOCKED_EXTERNAL: CI failed {live['ci_failures']}x")
                        return 20
                    time.sleep(min(30, args.ci_retry_seconds))
                    continue
                if state == "unavailable":
                    live["last_result"] = f"PAUSED_EXTERNAL: {detail}"
                    write_json_atomic(live_state_path(root), live)
                    consolidate(root, live, result, [])
                    print(f"PAUSED_EXTERNAL: {detail}")
                    return 20
                waited = []
                for attempt in range(1, max(1, args.ci_retry_attempts) + 1):
                    if stop["requested"]:
                        break
                    if args.max_hours and (time.monotonic() - started) / 3600.0 >= args.max_hours:
                        live["last_result"] = "PAUSED_BUDGET: time budget reached while waiting for CI"
                        write_json_atomic(live_state_path(root), live)
                        consolidate(root, live, result, [])
                        print("PAUSED_BUDGET")
                        return 10
                    waited.append(attempt)
                    verified = gate.evaluate(root, verify_ci=True)
                    if verified["verdict"] == "COMPLETE":
                        live["last_result"] = "COMPLETE certified by the terminal gate and remote CI"
                        write_json_atomic(live_state_path(root), live)
                        consolidate(root, live, verified, [])
                        print("gate=COMPLETE")
                        return 0
                    state, detail = ci_state(verified)
                    if state in {"failed", "unavailable", "stale"}:
                        break
                    time.sleep(max(1, args.ci_retry_seconds))
                live["last_result"] = (f"PAUSED_EXTERNAL: remote CI still pending after "
                                       f"{len(waited)} checks")
                write_json_atomic(live_state_path(root), live)
                consolidate(root, live, result, [])
                print("PAUSED_EXTERNAL: CI pending")
                return 20

            if args.max_iterations and run_iterations >= args.max_iterations:
                live["last_result"] = (f"PAUSED_BUDGET: invocation limit {args.max_iterations} "
                                       f"reached (historical iteration {live.get('iteration', 0)}); "
                                       f"previous={live.get('last_result', '')}")
                if not args.dry_run:
                    write_json_atomic(live_state_path(root), live)
                print(f"gate={result['verdict']} batch=- limit={args.max_iterations}")
                return 10
            if args.max_hours and (time.monotonic() - started) / 3600.0 >= args.max_hours:
                live["last_result"] = (f"PAUSED_BUDGET: time budget {args.max_hours}h reached; "
                                       f"previous={live.get('last_result', '')}")
                if not args.dry_run:
                    write_json_atomic(live_state_path(root), live)
                return 10

            batch = select_batch(root, backlog, set(live.get("avoided") or []), live.get("lane", "defect"))
            if not batch:
                # No independent batch remains under the avoidance set: resume
                # avoided tasks with a different strategy; never stop globally.
                if live.get("avoided") and int(live.get("avoid_cycles") or 0) < 2:
                    live["avoid_cycles"] = int(live.get("avoid_cycles") or 0) + 1
                    live["avoided"] = []
                    batch = select_batch(root, backlog, set(), live.get("lane", "defect"))
                    live["last_result"] = "RESUME: avoided set cleared after no independent batch"
                if not batch and live.get("avoid_cycles"):
                    live["last_result"] = ("PAUSED_STAGNATION: no executable task after "
                                           "clearing the avoided set twice")
                    if not args.dry_run:
                        write_json_atomic(live_state_path(root), live)
                        consolidate(root, live, result, [])
                    print("PAUSED_STAGNATION")
                    return 10
            if not batch:
                live["last_result"] = "BLOCKED: no executable task remains"
                if not args.dry_run:
                    write_json_atomic(live_state_path(root), live)
                    consolidate(root, live, result, [])
                return 20

            if args.dry_run:
                print(f"gate={result['verdict']} lane={live.get('lane')} batch="
                      f"{','.join(item['id'] for item in batch)}")
                print(build_prompt(root, batch, strategy_for(0)))
                return 0

            run_iterations += 1
            live["run_iterations"] = run_iterations
            live["iteration"] = int(live.get("iteration") or 0) + 1
            batch_ids = [item["id"] for item in batch]
            batch_key = ",".join(batch_ids)
            strikes_by_task = {task_id: int((live.get("task_strikes") or {}).get(task_id) or 0)
                               for task_id in batch_ids}
            lowest = min(strikes_by_task.values()) if strikes_by_task else 0
            strategy = strategy_for(lowest)
            live["last_result"] = f"RUNNING: {batch_key} ({strategy})"
            write_json_atomic(live_state_path(root), live)

            before = semantic_fingerprint(root)
            log_path = live_dir(root) / "logs" / f"iteration-{live['iteration']:04d}.log"
            command = [args.opencode_bin, "run", "--model", args.model,
                       "--agent", args.agent,
                       "--title", f"SCI-R3 iteration {live['iteration']}: {batch_key}"]
            if args.approve_noninteractive:
                command.append("--auto")
            command.append(build_prompt(root, batch, strategy))
            started_child = time.monotonic()
            remaining = None
            if args.max_hours:
                remaining = args.max_hours * 3600 - (time.monotonic() - started)
            effective_timeout = args.iteration_timeout
            if remaining is not None:
                effective_timeout = min(effective_timeout or remaining, remaining)
            code, interrupted, timed_out = run_child(command, log_path, effective_timeout, stop,
                                                     root, env=child_env(child_extra))
            elapsed = round(time.monotonic() - started_child, 1)
            if timed_out:
                # The smallest applicable limit fired: iteration timeout or the
                # remaining invocation budget. Stop, keep the work, persist.
                live["last_result"] = (
                    f"PAUSED_BUDGET: child stopped after {elapsed}s "
                    f"(iteration timeout {args.iteration_timeout}s, "
                    f"remaining budget {None if remaining is None else round(remaining)}s); "
                    f"previous={live.get('last_result', '')}")
                write_json_atomic(live_state_path(root), live)
                consolidate(root, live, gate.evaluate(root), batch)
                write_iteration_meta(root, live["iteration"], {
                    "iteration": live["iteration"], "batch": batch_ids, "agent": args.agent,
                    "model": args.model, "exit_code": code, "seconds": elapsed,
                    "outcome": "paused_budget", "permission_denied": False,
                    "effective_timeout": round(effective_timeout or 0, 1),
                })
                print("PAUSED_BUDGET: child exceeded the effective budget")
                return 10
            if interrupted:
                live["last_result"] = "PAUSED: child interrupted"
                write_json_atomic(live_state_path(root), live)
                consolidate(root, live, gate.evaluate(root), batch)
                write_iteration_meta(root, live["iteration"], {
                    "iteration": live["iteration"], "batch": batch_ids, "agent": args.agent,
                    "model": args.model, "exit_code": code, "seconds": elapsed,
                    "outcome": "interrupted", "permission_denied": False,
                })
                return 130

            denied = log_permission_denied(log_path)
            after = semantic_fingerprint(root)
            progressed = before != after

            if denied:
                # A general approval failure is not the fault of the selected
                # tasks: it must not consume strikes.
                live["last_result"] = (
                    "PAUSED_PERMISSION: the child could not answer an approval; "
                    "add --approve-noninteractive or extend .opencode/opencode.jsonc")
                write_json_atomic(live_state_path(root), live)
                write_iteration_meta(root, live["iteration"], {
                    "iteration": live["iteration"], "batch": batch_ids, "agent": args.agent,
                    "model": args.model, "exit_code": code, "seconds": elapsed,
                    "outcome": "permission_denied", "permission_denied": True,
                    "approve_noninteractive": bool(args.approve_noninteractive),
                })
                consolidate(root, live, gate.evaluate(root), batch)
                print("PAUSED_PERMISSION: approvals rejected in a non-interactive run")
                return 11

            if progressed:
                for task_id in batch_ids:
                    live["task_strikes"][task_id] = 0
                live.setdefault("avoided", [])
                live["avoided"] = [item for item in live["avoided"] if item not in batch_ids]
                live["last_result"] = f"PROGRESS: {batch_key}; opencode_exit={code}"
            else:
                for task_id in batch_ids:
                    live["task_strikes"][task_id] = strikes_by_task[task_id] + 1
                    if live["task_strikes"][task_id] >= args.task_max_strikes:
                        live.setdefault("postponed", {})[task_id] = strategy_for(
                            live["task_strikes"][task_id])
                live["avoided"] = sorted(set(live.get("avoided", [])) | set(batch_ids))
                live["last_result"] = (f"NO_PROGRESS: {batch_key}; "
                                       f"strikes={max(live['task_strikes'][t] for t in batch_ids)}; "
                                       f"next={strategy_for(lowest + 1)}; opencode_exit={code}")
            write_iteration_meta(root, live["iteration"], {
                "iteration": live["iteration"], "batch": batch_ids, "agent": args.agent,
                "model": args.model, "exit_code": code, "seconds": elapsed,
                "outcome": "progress" if progressed else "no_progress",
                "permission_denied": False,
                "approve_noninteractive": bool(args.approve_noninteractive),
                "head": gate.head(root),
                "criteria_verified": after.get("criteria_verified"),
                "scenarios_pass": len(after.get("scenarios") or ()),
                "next": strategy_for(lowest + 1),
            })
            # Alternate productive lanes so criteria, scenarios and history all advance.
            live["lane"] = {"defect": "criterion", "criterion": "scenario",
                            "scenario": "infrastructure", "infrastructure": "criterion"}.get(
                live.get("lane", "defect"), "criterion")
            write_json_atomic(live_state_path(root), live)

            result = gate.evaluate(root)
            if result["verdict"] == "ERROR":
                gate.record_state(result, root)
                result = gate.evaluate(root)
            if progressed:
                consolidate(root, live, result, batch)

            if not progressed and code not in (0, None):
                # Transient infrastructure failure: bounded backoff, then continue.
                time.sleep(min(60, 5 * (lowest + 1)))
    finally:
        if fd is not None:
            release_lock(lock, fd)


if __name__ == "__main__":
    sys.exit(main())
