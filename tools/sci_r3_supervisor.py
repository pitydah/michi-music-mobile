#!/usr/bin/env python3
"""External SCI-R3 supervisor (LOOP-hardened).

Persistent, resumable execution.  The model's prose and OpenCode's exit code are
never a verdict: only the terminal gate and durable evidence decide.

Exit codes: 0 COMPLETE, 10 CONTINUE/limit, 20 BLOCKED, 30 ERROR, 3 lock held,
130 interrupted.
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
LOCK_NAME = "supervisor.lock"
NESTED_ENV = "SCI_R3_SUPERVISOR_ACTIVE"
EXECUTABLE = {"PENDING", "IN_PROGRESS", "IMPLEMENTED", "VERIFYING", "REOPENED"}
SEMANTIC_KINDS = {"test", "audit", "ci", "independent_audit"}


def now() -> str:
    return datetime.now(timezone.utc).replace(microsecond=0).isoformat()


def docs(root: Path) -> Path:
    return matrices.docs_dir(root)


def live_dir(root: Path) -> Path:
    path = root / ".sci-r3"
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
    lock = live_dir(root) / LOCK_NAME
    payload = json.dumps({"pid": os.getpid(), "started_at": now()}).encode()
    try:
        fd = os.open(lock, os.O_CREAT | os.O_EXCL | os.O_WRONLY, 0o600)
        os.write(fd, payload)
        os.close(fd)
        return lock
    except FileExistsError:
        existing = read_json(lock)
        pid = int(existing.get("pid") or 0)
        if process_alive(pid):
            raise SystemExit(3)
        lock.unlink(missing_ok=True)
        fd = os.open(lock, os.O_CREAT | os.O_EXCL | os.O_WRONLY, 0o600)
        os.write(fd, payload)
        os.close(fd)
        return lock


def release_lock(lock: Path) -> None:
    try:
        payload = read_json(lock)
        if int(payload.get("pid") or 0) == os.getpid():
            lock.unlink(missing_ok=True)
    except Exception:  # noqa: BLE001
        lock.unlink(missing_ok=True)


def load_backlog(root: Path) -> dict:
    return matrices.load_backlog(root)


def dependencies_ready(entry: dict, by_id: dict[str, dict]) -> bool:
    return all(by_id.get(dep, {}).get("status") == "VERIFIED"
               for dep in entry.get("dependencies", []))


def select_batch(root: Path, backlog: dict, avoid: set[str], lane: str) -> list[dict]:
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
    scenarios = read_json(docs(root) / "SCI_R3_ADVERSARIAL_MATRIX.json").get("scenarios", [])
    pending_scenarios = [row for row in scenarios if row.get("status") != "PASS"]
    pending_scenarios = [row for row in pending_scenarios if row.get("id") not in avoid]
    pending_scenarios.sort(key=lambda row: (row.get("family", ""), row["id"]))

    if defects:
        return defects[:2]
    adaptations = backlog.get("adaptations", {})
    all_criteria = all(entry.get("status") == "VERIFIED" for entry in tasks
                       if entry.get("kind") == "criterion")
    all_scenarios = not pending_scenarios
    if all_criteria and all_scenarios and adaptations.get("status") == "COMPLETE":
        audit = next((entry for entry in tasks if entry["id"] == "INF-07"
                      and entry.get("status") in EXECUTABLE and "INF-07" not in avoid), None)
        if audit is not None:
            return [audit]
    if lane == "scenario" and pending_scenarios:
        return [{"id": row["id"], "kind": "scenario", "priority": "P1",
                 "contract": f"{row['precondition']} → {row['operation']} → {row['expected']}",
                 "next_action": "Ejecutar la prueba real, registrar resultado y vincular evidencia."}
                for row in pending_scenarios[:15]]
    if lane == "infrastructure":
        adaptations = backlog.get("adaptations", {})
        if adaptations.get("status") != "COMPLETE" and "INF-06" not in avoid:
            return [next(entry for entry in tasks if entry["id"] == "INF-06")]
        if pending_scenarios and "INF-05" not in avoid:
            return [next(entry for entry in tasks if entry["id"] == "INF-05")]
        if infrastructural:
            return infrastructural[:2]
    if criteria:
        # Group by weight block to reuse shared implementation and test evidence.
        criteria.sort(key=lambda entry: (0 if entry.get("priority") == "P0" else 1,
                                         entry.get("weight_block", ""), entry["id"]))
        block = criteria[0].get("weight_block")
        same = [entry for entry in criteria if entry.get("weight_block") == block][:12]
        return same
    if pending_scenarios:
        return [{"id": row["id"], "kind": "scenario", "priority": "P1",
                 "contract": f"{row['precondition']} → {row['operation']} → {row['expected']}",
                 "next_action": "Ejecutar la prueba real, registrar resultado y vincular evidencia."}
                for row in pending_scenarios[:15]]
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
    for record in gate.evidence_for_task(task, records):
        if record.get("result") != "PASS":
            continue
        sha = record.get("sha") or ""
        if not gate.is_ancestor(root, sha, tip):
            continue
        paths = list(record.get("paths") or []) + list(task.get("implementation") or [])
        if any(path and not (root / path).exists() for path in paths):
            continue
        if gate.later_changes(root, sha, paths):
            continue
        if task.get("priority") == "P0" and record.get("kind") not in {"test", "audit", "ci"}:
            continue
        return True
    return False


def reconcile_invalidations(root: Path, backlog: dict, tip: str) -> list[str]:
    evidence_path = docs(root) / "SCI_R3_EVIDENCE.jsonl"
    records = [json.loads(line) for line in evidence_path.read_text(encoding="utf-8").splitlines()
               if line.strip()] if evidence_path.exists() else []
    by_task: dict[str, list[dict]] = {}
    for record in records:
        by_task.setdefault(record.get("task_id", ""), []).append(record)
    reopened = []
    for task in backlog.get("tasks", []):
        if task.get("status") != "VERIFIED":
            continue
        if _task_evidence(root, task, by_task.get(task["id"], []), tip):
            continue
        task["status"] = "REOPENED"
        task["attempts"] = int(task.get("attempts") or 0) + 1
        task["reopen_reason"] = "Evidencia invalidada por cambio posterior o ausente"
        task["next_action"] = "Reejecutar la prueba real y registrar evidencia en el HEAD vigente."
        reopened.append(task["id"])
    if reopened:
        (docs(root) / "SCI_R3_BACKLOG.json").write_text(
            json.dumps(backlog, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        (docs(root) / "SCI_ORIGINAL_CRITERIA_TRACEABILITY.md").write_text(
            matrices.render_traceability(backlog, root), encoding="utf-8")
    return reopened


def semantic_fingerprint(root: Path) -> dict:
    backlog = load_backlog(root)
    tasks = backlog.get("tasks", [])
    verified = {entry["id"] for entry in tasks if entry.get("status") == "VERIFIED"}
    reopened = {entry["id"] for entry in tasks if entry.get("status") == "REOPENED"}
    evidence_path = docs(root) / "SCI_R3_EVIDENCE.jsonl"
    evidence_ids = set()
    task_ids = {entry["id"] for entry in tasks}
    tip = gate.head(root)
    if evidence_path.exists():
        for line in evidence_path.read_text(encoding="utf-8").splitlines():
            if not line.strip():
                continue
            record = json.loads(line)
            if record.get("kind") not in SEMANTIC_KINDS:
                continue
            if record.get("result") not in {"PASS", "FAIL"}:
                continue
            if record.get("task_id") not in task_ids:
                continue
            if not gate.is_ancestor(root, record.get("sha") or "", tip):
                continue
            evidence_ids.add((record.get("id"), record.get("result"), record.get("task_id")))
    matrix = read_json(docs(root) / "SCI_R3_ADVERSARIAL_MATRIX.json")
    scenarios = {row["id"] for row in matrix.get("scenarios", []) if row.get("status") == "PASS"}
    adaptations = int(backlog.get("adaptations", {}).get("classified") or 0)
    return {
        "verified": verified,
        "reopened": reopened,
        "evidence": evidence_ids,
        "scenarios": scenarios,
        "adaptations": adaptations,
        "criteria_verified": len([entry for entry in tasks
                                  if entry.get("kind") == "criterion"
                                  and entry.get("status") == "VERIFIED"]),
    }


def strategy_for(strikes: int) -> str:
    return {
        0: "ejecución directa y prueba dirigida",
        1: "reducir el caso de reproducción y revisar el consumidor productivo",
        2: "auditoría read-only independiente y comparación con el contrato original",
        3: "dividir el lote y resolver primero la dependencia más pequeña",
    }.get(strikes, "posponer esta tarea y continuar con un lote independiente")


def consolidate(root: Path, live: dict, result: dict, batch: list[dict]) -> None:
    """Persist a semantic checkpoint and commit only certification docs.

    Productive code remains the agent's responsibility; this keeps the gate's
    clean-worktree requirement compatible with mutable operational state.
    """
    docs_dir = docs(root)
    state = read_json(docs_dir / "SCI_R3_EXECUTION_STATE.json")
    state.update({
        "iteration": live.get("iteration", 0),
        "updated_at": now(),
        "head": result.get("head"),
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
        f"- HEAD: `{result.get('head')}`\n"
        f"- Branch: `{result.get('branch')}`\n"
        f"- Gate: **{result.get('verdict')}** ({result.get('code')})\n"
        f"- Active batch: {', '.join(item['id'] for item in batch) or 'none'}\n"
        f"- Criteria open: {result.get('counts', {}).get('criteria_open')}\n"
        f"- Open P0: {result.get('counts', {}).get('open_p0')}\n"
        f"- Scenarios open: {result.get('counts', {}).get('scenarios_open')}\n"
        f"- Adaptations classified: {result.get('counts', {}).get('adaptations_classified')}\n"
        f"- Last result: {live.get('last_result', '')}\n\n"
        "Resume with the mandate and the terminal gate. Do not reconstruct the plan.\n",
        encoding="utf-8",
    )
    paths = ["docs/development/super-cross-integration"]
    code, _ = gate.git(root, "add", *paths)
    if code == 0:
        code, diff = gate.git(root, "diff", "--cached", "--name-only")
        if code == 0 and diff.strip():
            gate.git(root, "commit", "-m",
                     f"chore(sci): checkpoint after {', '.join(item['id'] for item in batch[:3])}",
                     "--", *paths)


def run_child(command: list[str], log_path: Path, timeout: float, stop: dict, root: Path) -> tuple[int, bool]:
    log_path.parent.mkdir(parents=True, exist_ok=True)
    with log_path.open("w", encoding="utf-8") as log:
        log.write(f"$ {' '.join(command)}\n\n")
        log.flush()
        proc = subprocess.Popen(command, cwd=str(root), stdout=log, stderr=subprocess.STDOUT,
                                text=True, env=child_env(), start_new_session=True)
        started = time.monotonic()
        while True:
            code = proc.poll()
            if code is not None:
                return code, False
            if stop.get("requested"):
                terminate_group(proc)
                return -signal.SIGINT, True
            if timeout and time.monotonic() - started > timeout:
                terminate_group(proc)
                return -signal.SIGTERM, False
            time.sleep(1)


def terminate_group(proc: subprocess.Popen) -> None:
    try:
        os.killpg(os.getpgid(proc.pid), signal.SIGTERM)
        proc.wait(timeout=20)
    except Exception:  # noqa: BLE001
        try:
            os.killpg(os.getpgid(proc.pid), signal.SIGKILL)
        except Exception:  # noqa: BLE001
            proc.kill()


def child_env() -> dict:
    env = dict(os.environ)
    env[NESTED_ENV] = "1"
    return env


def load_live(root: Path) -> dict:
    state = read_json(live_state_path(root))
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


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root", default=str(Path(__file__).resolve().parents[1]))
    parser.add_argument("--model", default=DEFAULT_MODEL)
    parser.add_argument("--opencode-bin", default="opencode")
    parser.add_argument("--max-iterations", type=int, default=0)
    parser.add_argument("--max-hours", type=float, default=0.0)
    parser.add_argument("--task-max-strikes", type=int, default=4)
    parser.add_argument("--ci-retry-seconds", type=int, default=60)
    parser.add_argument("--iteration-timeout", type=float, default=14400.0)
    parser.add_argument("--dry-run", action="store_true")
    parser.add_argument("--allow-nested", action="store_true")
    args = parser.parse_args()

    root = Path(args.root).resolve()
    if os.environ.get(NESTED_ENV) and not args.allow_nested:
        print("refusing recursive supervisor launch inside a supervised run")
        return 30

    lock = acquire_lock(root)
    stop = {"requested": False}

    def handle(_signum, _frame):
        stop["requested"] = True

    signal.signal(signal.SIGINT, handle)
    signal.signal(signal.SIGTERM, handle)

    try:
        live = load_live(root)
        started = time.monotonic()
        while True:
            if stop["requested"]:
                live["last_result"] = "PAUSED: supervisor interrupted"
                write_json_atomic(live_state_path(root), live)
                return 130

            backlog = load_backlog(root)
            tip = gate.head(root)
            reopened = reconcile_invalidations(root, backlog, tip)
            if reopened:
                live["last_result"] = f"REOPENED: {', '.join(reopened[:6])}"
                backlog = load_backlog(root)

            result = gate.evaluate(root)
            if result["verdict"] == "ERROR":
                gate.record_state(result, root)
                retry = gate.evaluate(root)
                if retry["verdict"] != "ERROR":
                    result = retry
            if result["verdict"] == "ERROR":
                live["last_result"] = "ERROR: integrity failure at the terminal gate"
                write_json_atomic(live_state_path(root), live)
                consolidate(root, live, result, [])
                return 30
            if result.get("phase") in {"READY_FOR_REMOTE_VERIFICATION", "REMOTE_CI_PENDING"}:
                verified = gate.evaluate(root, verify_ci=True)
                if verified["verdict"] == "COMPLETE":
                    live["last_result"] = "COMPLETE certified by the terminal gate and remote CI"
                    write_json_atomic(live_state_path(root), live)
                    consolidate(root, live, verified, [])
                    return 0
                live["last_result"] = (f"{verified.get('phase')}: remote CI pending; "
                                       f"retry in {args.ci_retry_seconds}s")
                write_json_atomic(live_state_path(root), live)
                time.sleep(max(0, args.ci_retry_seconds))
                continue
            if result["verdict"] == "COMPLETE":
                live["last_result"] = "COMPLETE certified by the local gate"
                write_json_atomic(live_state_path(root), live)
                consolidate(root, live, result, [])
                return 0

            if args.max_iterations and int(live.get("iteration") or 0) >= args.max_iterations:
                live["last_result"] = (f"CONTINUE: iteration limit {args.max_iterations} reached; "
                                       f"previous={live.get('last_result', '')}")
                write_json_atomic(live_state_path(root), live)
                return 10
            if args.max_hours and (time.monotonic() - started) / 3600.0 >= args.max_hours:
                live["last_result"] = (f"CONTINUE: time budget {args.max_hours}h reached; "
                                       f"previous={live.get('last_result', '')}")
                write_json_atomic(live_state_path(root), live)
                return 10

            batch = select_batch(root, backlog, set(live.get("avoided") or []), live.get("lane", "defect"))
            if not batch:
                # No independent batch remains under the avoidance set: resume
                # avoided tasks with a different strategy; never stop globally.
                if live.get("avoided"):
                    live["avoided"] = []
                    batch = select_batch(root, backlog, set(), live.get("lane", "defect"))
                    live["last_result"] = "RESUME: avoided set cleared after no independent batch"
            if not batch:
                live["last_result"] = "BLOCKED: no executable task remains"
                write_json_atomic(live_state_path(root), live)
                consolidate(root, live, result, [])
                return 20

            if args.dry_run:
                print(f"gate={result['verdict']} lane={live.get('lane')} batch="
                      f"{','.join(item['id'] for item in batch)}")
                print(build_prompt(root, batch, strategy_for(0)))
                return 0

            live["iteration"] = int(live.get("iteration") or 0) + 1
            batch_key = ",".join(item["id"] for item in batch)
            strikes = int((live.get("task_strikes") or {}).get(batch_key) or 0)
            strategy = strategy_for(strikes)
            live["last_result"] = f"RUNNING: {batch_key} ({strategy})"
            write_json_atomic(live_state_path(root), live)

            before = semantic_fingerprint(root)
            log_path = live_dir(root) / "logs" / f"iteration-{live['iteration']:04d}.log"
            command = [args.opencode_bin, "run", "--model", args.model,
                       "--title", f"SCI-R3 iteration {live['iteration']}: {batch_key}",
                       build_prompt(root, batch, strategy)]
            code, interrupted = run_child(command, log_path, args.iteration_timeout, stop, root)
            if interrupted:
                live["last_result"] = "PAUSED: child interrupted"
                write_json_atomic(live_state_path(root), live)
                consolidate(root, live, gate.evaluate(root), batch)
                return 130

            after = semantic_fingerprint(root)
            progressed = before != after
            if progressed:
                live["task_strikes"][batch_key] = 0
                live["avoided"] = [item for item in live.get("avoided", []) if item not in {b["id"] for b in batch}]
                live["last_result"] = f"PROGRESS: {batch_key}; opencode_exit={code}"
            else:
                live["task_strikes"][batch_key] = strikes + 1
                live["avoided"] = sorted(set(live.get("avoided", [])) | {item["id"] for item in batch})
                live["last_result"] = (f"NO_PROGRESS: {batch_key}; strikes={strikes + 1}; "
                                       f"next={strategy_for(strikes + 1)}; opencode_exit={code}")
            # Alternate productive lanes so criteria, scenarios and history all advance.
            live["lane"] = {"defect": "criterion", "criterion": "scenario",
                            "scenario": "infrastructure", "infrastructure": "criterion"}.get(
                live.get("lane", "defect"), "criterion")
            # A task that reached the strike ceiling is postponed, not fatal.
            if strikes + 1 >= args.task_max_strikes:
                live.setdefault("postponed", {})[batch_key] = strategy_for(strikes + 1)
            write_json_atomic(live_state_path(root), live)

            result = gate.evaluate(root)
            if result["verdict"] == "ERROR":
                gate.record_state(result, root)
                result = gate.evaluate(root)
            if progressed:
                consolidate(root, live, result, batch)

            if result["verdict"] == "COMPLETE":
                verified = gate.evaluate(root, verify_ci=True)
                if verified["verdict"] == "COMPLETE":
                    consolidate(root, live, verified, batch)
                    return 0
            if not progressed and code not in (0, None):
                # Transient infrastructure failure: bounded backoff, then continue.
                time.sleep(min(60, 5 * (strikes + 1)))
    finally:
        release_lock(lock)


if __name__ == "__main__":
    sys.exit(main())
