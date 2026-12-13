#!/usr/bin/env python3
"""External SCI-R3 supervisor.

Runs the terminal gate, selects the next realizable task, invokes OpenCode, then
re-reads persistent state.  The model's prose and the OpenCode exit code are
never treated as a verdict.

Exit codes: 0 COMPLETE, 10 CONTINUE/limit, 20 BLOCKED/stagnation, 30 ERROR,
3 lock held, 130 interrupted.
"""

from __future__ import annotations

import argparse
import hashlib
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
LOCK_NAME = "sci_r3_supervisor.lock"
NESTED_ENV = "SCI_R3_SUPERVISOR_ACTIVE"
EXECUTABLE = {"PENDING", "IN_PROGRESS", "IMPLEMENTED", "VERIFYING", "REOPENED"}


def now() -> str:
    return datetime.now(timezone.utc).replace(microsecond=0).isoformat()


def docs(root: Path) -> Path:
    return matrices.docs_dir(root)


def read_json(path: Path, default: dict | None = None) -> dict:
    try:
        return json.loads(path.read_text(encoding="utf-8"))
    except Exception:  # noqa: BLE001
        return dict(default or {})


def write_json_atomic(path: Path, payload: dict) -> None:
    temp = path.with_suffix(path.suffix + ".tmp")
    temp.write_text(json.dumps(payload, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    temp.replace(path)


def process_alive(pid: int) -> bool:
    if pid <= 0:
        return False
    try:
        os.kill(pid, 0)
    except ProcessLookupError:
        return False
    except PermissionError:
        return True
    return True


def acquire_lock(root: Path) -> Path:
    lock = root / "build" / "sci-r3-supervisor" / LOCK_NAME
    lock.parent.mkdir(parents=True, exist_ok=True)
    if lock.exists():
        try:
            payload = json.loads(lock.read_text(encoding="utf-8"))
        except Exception:  # noqa: BLE001
            payload = {}
        pid = int(payload.get("pid") or 0)
        if process_alive(pid):
            raise SystemExit(3)
        lock.unlink(missing_ok=True)
    lock.write_text(json.dumps({"pid": os.getpid(), "started_at": now()}), encoding="utf-8")
    return lock


def release_lock(lock: Path) -> None:
    try:
        payload = json.loads(lock.read_text(encoding="utf-8"))
        if int(payload.get("pid") or 0) == os.getpid():
            lock.unlink(missing_ok=True)
    except Exception:  # noqa: BLE001
        lock.unlink(missing_ok=True)


def load_backlog(root: Path) -> dict:
    return matrices.load_backlog(root)


def select_task(backlog: dict, avoid: set[str]) -> dict | None:
    by_id = {entry["id"]: entry for entry in backlog.get("tasks", [])}
    eligible = []
    for entry in backlog.get("tasks", []):
        if entry.get("status") not in EXECUTABLE or entry["id"] in avoid:
            continue
        if all(by_id.get(dep, {}).get("status") == "VERIFIED"
               for dep in entry.get("dependencies", [])):
            eligible.append(entry)
    eligible.sort(key=lambda entry: (0 if entry.get("priority") == "P0" else 1,
                                     0 if entry.get("kind") == "defect" else 1, entry["id"]))
    return eligible[0] if eligible else None


def build_prompt(root: Path, task: dict) -> str:
    return f"""Recupera SCI-R3 desde el estado persistente. Verifica el gate terminal. \
Si no está completo, ejecuta la tarea seleccionada, compruébala adversarialmente, \
persiste la evidencia y continúa. No declares finalización mientras queden \
obligaciones software pendientes. No reinicies el plan. No abras otro sprint.

Repositorio: {root}
Lee primero:
- docs/development/super-cross-integration/SCI_R3_MASTER_MANDATE.md
- docs/development/super-cross-integration/SCI_R3_EXECUTION_STATE.json
- docs/development/super-cross-integration/SCI_R3_BACKLOG.json
- docs/development/super-cross-integration/SCI_R3_EVIDENCE.jsonl

Tarea seleccionada: {task['id']} ({task.get('kind')}, {task.get('priority')})
Contrato: {task.get('contract')}
Próxima acción registrada: {task.get('next_action')}

Reglas obligatorias:
- IMPLEMENTED no es VERIFIED. Un PASS genérico no verifica un criterio.
- Toda evidencia VERIFIED debe incluir comando, resultado, SHA ancestro de HEAD y rutas productivas existentes.
- Si modificas una ruta después de una evidencia, esa evidencia queda invalidada.
- No reduzcas denominadores, no inventes resultados, no conviertas BLOCKED_EXTERNAL en VERIFIED.
- No toques master, no crees otra rama/PR, no hagas force-push ni releases.
- Al terminar, actualiza SCI_R3_BACKLOG.json, SCI_R3_EVIDENCE.jsonl, \
SCI_R3_EXECUTION_STATE.json y SCI_R3_CHECKPOINT.md, re-renderiza con \
`python3 tools/sci_r3_matrices.py render` y ejecuta \
`python3 tools/sci_r3_terminal_gate.py --record-state`.
- No emitas un informe final como sustituto del trabajo; continúa con la siguiente tarea realizable.
"""


def fingerprint(root: Path) -> dict:
    backlog = load_backlog(root)
    evidence_path = docs(root) / "SCI_R3_EVIDENCE.jsonl"
    evidence_count = sum(1 for line in evidence_path.read_text(encoding="utf-8").splitlines() if line.strip()) \
        if evidence_path.exists() else 0
    scenario_path = docs(root) / "SCI_R3_ADVERSARIAL_MATRIX.json"
    scenario_payload = read_json(scenario_path)
    passed = sum(1 for row in scenario_payload.get("scenarios", []) if row.get("status") == "PASS")
    code, head = gate.git(root, "rev-parse", "HEAD")
    return {
        "head": head if code == 0 else "",
        "statuses": {entry["id"]: entry.get("status") for entry in backlog.get("tasks", [])},
        "evidence": evidence_count,
        "scenarios_passed": passed,
        "adaptations": backlog.get("adaptations", {}).get("classified", 0),
        "traceability": hashlib.sha256(
            (docs(root) / "SCI_ORIGINAL_CRITERIA_TRACEABILITY.md").read_bytes()
        ).hexdigest() if (docs(root) / "SCI_ORIGINAL_CRITERIA_TRACEABILITY.md").exists() else "",
    }


def update_state(root: Path, **fields) -> None:
    path = docs(root) / "SCI_R3_EXECUTION_STATE.json"
    state = read_json(path)
    state.update(fields)
    state["updated_at"] = now()
    write_json_atomic(path, state)


def run_child(command: list[str], log_path: Path, timeout: float, stop: dict) -> tuple[int, bool]:
    log_path.parent.mkdir(parents=True, exist_ok=True)
    with log_path.open("w", encoding="utf-8") as log:
        log.write(f"$ {' '.join(command)}\n\n")
        log.flush()
        proc = subprocess.Popen(command, cwd=str(command_root(command)), stdout=log,
                                stderr=subprocess.STDOUT, text=True, env=child_env())
        started = time.monotonic()
        while True:
            code = proc.poll()
            if code is not None:
                return code, False
            if stop.get("requested"):
                proc.terminate()
                try:
                    proc.wait(timeout=20)
                except subprocess.TimeoutExpired:
                    proc.kill()
                return -signal.SIGINT, True
            if timeout and time.monotonic() - started > timeout:
                proc.terminate()
                try:
                    proc.wait(timeout=20)
                except subprocess.TimeoutExpired:
                    proc.kill()
                return -signal.SIGTERM, False
            time.sleep(1)


def command_root(command: list[str]) -> str:
    # The repository root is carried in the supervisor state; this fallback is
    # only used to satisfy Popen's cwd typing before the real root is injected.
    return os.environ.get("SCI_R3_WORKDIR", os.getcwd())


def child_env() -> dict:
    env = dict(os.environ)
    env[NESTED_ENV] = "1"
    return env


def write_checkpoint(root: Path, task: dict | None, result: dict, note: str) -> None:
    path = docs(root) / "SCI_R3_CHECKPOINT.md"
    path.write_text(
        "# SCI-R3 checkpoint\n\n"
        f"- Updated: {now()}\n"
        f"- HEAD: `{result.get('head')}`\n"
        f"- Branch: `{result.get('branch')}`\n"
        f"- Gate: **{result.get('verdict')}** ({result.get('code')})\n"
        f"- Active task: `{task['id'] if task else 'none'}`\n"
        f"- Last supervisor note: {note}\n"
        f"- Criteria open: {result.get('counts', {}).get('criteria_open')}\n"
        f"- Open P0: {result.get('counts', {}).get('open_p0')}\n"
        f"- Scenarios open: {result.get('counts', {}).get('scenarios_open')}\n\n"
        "Resume with `python3 tools/sci_r3_terminal_gate.py --record-state` and the "
        "mandate. Do not reconstruct the plan.\n",
        encoding="utf-8")


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root", default=str(Path(__file__).resolve().parents[1]))
    parser.add_argument("--model", default=DEFAULT_MODEL)
    parser.add_argument("--opencode-bin", default="opencode")
    parser.add_argument("--max-iterations", type=int, default=0, help="0 = no arbitrary limit")
    parser.add_argument("--max-hours", type=float, default=0.0, help="0 = unlimited")
    parser.add_argument("--max-stagnation", type=int, default=3)
    parser.add_argument("--iteration-timeout", type=float, default=14400.0)
    parser.add_argument("--stagnation-backoff", type=int, default=0, help="seconds between stalled runs")
    parser.add_argument("--dry-run", action="store_true")
    parser.add_argument("--allow-nested", action="store_true")
    args = parser.parse_args()

    root = Path(args.root).resolve()
    if os.environ.get(NESTED_ENV) and not args.allow_nested:
        print("refusing recursive supervisor launch inside a supervised run")
        return 30
    os.environ["SCI_R3_WORKDIR"] = str(root)

    lock = acquire_lock(root)
    stop = {"requested": False}

    def handle(signum, _frame):
        stop["requested"] = True

    signal.signal(signal.SIGINT, handle)
    signal.signal(signal.SIGTERM, handle)

    try:
        state = read_json(docs(root) / "SCI_R3_EXECUTION_STATE.json")
        avoid = set(state.get("avoided_tasks") or [])
        iteration = int(state.get("iteration") or 0)
        started = time.monotonic()

        while True:
            if stop["requested"]:
                update_state(root, last_result="PAUSED: supervisor interrupted")
                write_checkpoint(root, None, gate.evaluate(root), "PAUSED by signal")
                return 130
            result = gate.evaluate(root)
            gate.record_state(result, root)
            if result["verdict"] == "ERROR":
                # A stale state head is repairable: record_state just bound it to
                # the current HEAD. Re-evaluate once before declaring corruption.
                retry = gate.evaluate(root)
                gate.record_state(retry, root)
                if retry["verdict"] != "ERROR":
                    result = retry
            if result["verdict"] == "ERROR":
                write_checkpoint(root, None, result, "ERROR: gate rejected the state")
                return 30
            if result["verdict"] == "COMPLETE":
                state = read_json(docs(root) / "SCI_R3_EXECUTION_STATE.json")
                state["last_result"] = "COMPLETE certified by the terminal gate"
                write_json_atomic(docs(root) / "SCI_R3_EXECUTION_STATE.json", state)
                write_checkpoint(root, None, result, "COMPLETE")
                return 0
            if result["verdict"] == "BLOCKED":
                update_state(root, last_result="BLOCKED: no executable task")
                write_checkpoint(root, None, result, "BLOCKED: classify external blockers")
                return 20

            backlog = load_backlog(root)
            task = select_task(backlog, avoid)
            if task is None:
                state = read_json(docs(root) / "SCI_R3_EXECUTION_STATE.json")
                state["last_result"] = "BLOCKED: all executable tasks avoided or dependency-blocked"
                write_json_atomic(docs(root) / "SCI_R3_EXECUTION_STATE.json", state)
                return 20

            if args.max_iterations and iteration >= args.max_iterations:
                previous = read_json(docs(root) / "SCI_R3_EXECUTION_STATE.json").get("last_result", "")
                update_state(root, last_result=f"CONTINUE: iteration limit {args.max_iterations} "
                                                f"reached; previous={previous}")
                return 10
            if args.max_hours and (time.monotonic() - started) / 3600.0 >= args.max_hours:
                update_state(root, last_result=f"CONTINUE: time budget {args.max_hours}h reached")
                return 10

            iteration += 1
            prompt = build_prompt(root, task)
            if args.dry_run:
                print(f"gate={result['verdict']} next={task['id']}")
                print(prompt)
                return 0

            update_state(root, iteration=iteration, active_task=task["id"],
                         last_result=f"RUNNING: {task['id']}")
            before = fingerprint(root)
            log_path = root / "build" / "sci-r3-supervisor" / f"iteration-{iteration:04d}.log"
            command = [args.opencode_bin, "run", "--model", args.model,
                       "--title", f"SCI-R3 iteration {iteration}: {task['id']}", prompt]
            code, interrupted = run_child(command, log_path, args.iteration_timeout, stop)
            if interrupted:
                update_state(root, last_result="PAUSED: child interrupted")
                return 130
            after_result = gate.evaluate(root)
            gate.record_state(after_result, root)
            after = fingerprint(root)
            progressed = before != after

            state = read_json(docs(root) / "SCI_R3_EXECUTION_STATE.json")
            stagnation = 0 if progressed else int(state.get("stagnation") or 0) + 1
            state["stagnation"] = stagnation
            state["last_result"] = (f"{'PROGRESS' if progressed else 'NO_PROGRESS'} after {task['id']}; "
                                    f"opencode_exit={code}; gate={after_result['verdict']}")
            if stagnation:
                avoid.add(task["id"])
            else:
                avoid = set()
            state["avoided_tasks"] = sorted(avoid)
            write_json_atomic(docs(root) / "SCI_R3_EXECUTION_STATE.json", state)
            write_checkpoint(root, task, after_result,
                             f"{'progress' if progressed else 'no progress'} after {task['id']}")

            if after_result["verdict"] == "COMPLETE":
                return 0
            if stagnation >= args.max_stagnation:
                state["last_result"] = f"BLOCKED_STAGNATION after {stagnation} stalled iterations"
                write_json_atomic(docs(root) / "SCI_R3_EXECUTION_STATE.json", state)
                return 20
            if not progressed and args.stagnation_backoff:
                time.sleep(min(args.stagnation_backoff, 60))
    finally:
        release_lock(lock)


if __name__ == "__main__":
    sys.exit(main())
