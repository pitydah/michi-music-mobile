#!/usr/bin/env python3
"""SCI-R3 canonical backlog and traceability matrix builder.

The annex ``SCI_R3_CRITERIOS_ORIGINALES.md`` is the only authoritative source
for the 170 active criteria.  This tool parses it, emits the task backlog with
frozen denominators and renders the human traceability matrix from that
backlog.  It never invents criterion descriptions and refuses to silently
change the active denominator.

Usage:
    python3 tools/sci_r3_matrices.py init
    python3 tools/sci_r3_matrices.py render
    python3 tools/sci_r3_matrices.py check
"""

from __future__ import annotations

import argparse
import hashlib
import json
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
DOCS = ROOT / "docs" / "development" / "super-cross-integration"
ANNEX = DOCS / "SCI_R3_CRITERIOS_ORIGINALES.md"
BACKLOG = DOCS / "SCI_R3_BACKLOG.json"
TRACEABILITY = DOCS / "SCI_ORIGINAL_CRITERIA_TRACEABILITY.md"

ALLOWED_STATUSES = (
    "PENDING",
    "IN_PROGRESS",
    "IMPLEMENTED",
    "VERIFYING",
    "VERIFIED",
    "FAILED",
    "REOPENED",
    "BLOCKED_EXTERNAL",
)

DENOMINATORS = {
    "criteria_active": 170,
    "criteria_touch_active": 68,
    "criteria_vis_active": 10,
    "criteria_mega_wave_active": 92,
    "touch_deferred": ["TOUCH-38", "TOUCH-44"],
    "vis_excluded": ["VIS-06", "VIS-08"],
    "scenarios_minimum": 120,
    "scenarios_historical_reference": 100,
    "ui9_paths_original": 403,
    "mega_wave_paths_post_base": 662,
    "shared_files_original": 17,
    "shared_files_post_base": 19,
    "union_paths_original": 1048,
    "union_paths_post_base": 1152,
    "adaptations_ui9": 75,
    "adaptations_mega_wave": 44,
}

SCI_BLOCKS = {
    "SCI-01": 5,
    "SCI-02": 10,
    "SCI-03": 15,
    "SCI-04": 10,
    "SCI-05": 10,
    "SCI-06": 10,
    "SCI-07": 10,
    "SCI-08": 8,
    "SCI-09": 5,
    "SCI-10": 7,
    "SCI-11": 5,
    "SCI-12": 5,
}

TOUCH_BLOCK_RANGES = (
    (1, 6, "SCI-06"),
    (7, 14, "SCI-11"),
    (15, 24, "SCI-04"),
    (25, 33, "SCI-08"),
    (34, 37, "SCI-07"),
    (39, 51, "SCI-06"),
    (52, 56, "SCI-11"),
    (57, 70, "SCI-08"),
)

MEGA_BLOCK_OVERRIDES = {
    "PLAY01": "SCI-03",
    "PLAY02": "SCI-05",
    "PLAY03": "SCI-05",
    "PLAY04": "SCI-05",
    "PLAY05": "SCI-03",
    "PLAY06": "SCI-03",
    "PLAY07": "SCI-05",
    "LIB01": "SCI-06",
    "LIB02": "SCI-06",
    "LIB03": "SCI-06",
    "LIB04": "SCI-09",
    "LIB05": "SCI-09",
    "LIB06": "SCI-09",
    "LIB07": "SCI-09",
    "LIB08": "SCI-09",
    "UI01": "SCI-07",
    "UI02": "SCI-07",
    "UI03": "SCI-07",
    "UI04": "SCI-07",
    "UI05": "SCI-07",
    "UI06": "SCI-07",
    "UI07": "SCI-08",
    "UI08": "SCI-05",
}


def _sha256(path: Path) -> str:
    digest = hashlib.sha256()
    digest.update(path.read_bytes())
    return digest.hexdigest()


def _cells(line: str) -> list[str]:
    text = line.strip()
    if not text.startswith("|"):
        raise ValueError(f"not a table row: {text!r}")
    return [cell.strip() for cell in text.strip("|").split("|")]


def docs_dir(root: Path = ROOT) -> Path:
    return root / "docs" / "development" / "super-cross-integration"


def parse_annex(root: Path = ROOT) -> dict:
    """Return active criteria and deferred rows, verbatim from the annex."""
    lines = (docs_dir(root) / "SCI_R3_CRITERIOS_ORIGINALES.md").read_text(encoding="utf-8").splitlines()
    section = 0
    touch: list[dict] = []
    vis: list[dict] = []
    mega: list[dict] = []
    for line in lines:
        if line.startswith("## 1."):
            section = 1
            continue
        if line.startswith("## 2."):
            section = 2
            continue
        if line.startswith("## 3."):
            section = 3
            continue
        if line.startswith("## 4."):
            section = 0
            continue
        if not line.startswith("|"):
            continue
        cells = _cells(line)
        if not cells or cells[0] in {"ID", "---"} or set(cells[0]) <= {"-", ":"}:
            continue
        ident = cells[0]
        if section == 1 and re.fullmatch(r"TOUCH-\d{2}", ident):
            touch.append({"id": ident, "description": cells[1]})
        elif section == 2 and re.fullmatch(r"VIS-\d{2}", ident):
            vis.append({"id": ident, "description": cells[1], "preparation": cells[2]})
        elif section == 3 and re.fullmatch(r"[A-Z]{2,4}\d{2}", ident):
            mega.append({"id": ident, "description": cells[1]})

    deferred = [row for row in touch if row["id"] in DENOMINATORS["touch_deferred"]]
    active_touch = [row for row in touch if row["id"] not in DENOMINATORS["touch_deferred"]]
    active_vis = [row for row in vis if row["id"] not in DENOMINATORS["vis_excluded"]]

    counts = {
        "touch_total": len(touch),
        "touch_active": len(active_touch),
        "vis_total": len(vis),
        "vis_active": len(active_vis),
        "mega_wave_active": len(mega),
        "criteria_active": len(active_touch) + len(active_vis) + len(mega),
    }
    expected = {
        "touch_total": 70,
        "touch_active": 68,
        "vis_total": 10,
        "vis_active": 10,
        "mega_wave_active": 92,
        "criteria_active": 170,
    }
    if counts != expected:
        raise SystemExit(f"annex denominator mismatch: {counts} != {expected}")
    return {
        "touch": active_touch,
        "vis": active_vis,
        "mega_wave": mega,
        "deferred": deferred,
        "counts": counts,
        "annex_sha256": _sha256(docs_dir(root) / "SCI_R3_CRITERIOS_ORIGINALES.md"),
    }


def touch_block(ident: str) -> str:
    number = int(ident.split("-")[1])
    for low, high, block in TOUCH_BLOCK_RANGES:
        if low <= number <= high:
            return block
    raise ValueError(f"TOUCH id outside the frozen ranges: {ident}")


def mega_block(ident: str) -> str:
    if ident in MEGA_BLOCK_OVERRIDES:
        return MEGA_BLOCK_OVERRIDES[ident]
    prefix = re.match(r"[A-Z]+", ident).group(0)
    return {
        "ST": "SCI-08",
        "PLAY": "SCI-03",
        "RTP": "SCI-10",
        "DSP": "SCI-07",
        "CF": "SCI-07",
        "DIAG": "SCI-05",
        "USB": "SCI-05",
        "FMT": "SCI-07",
        "LIB": "SCI-06",
        "UI": "SCI-08",
        "QA": "SCI-12",
    }[prefix]


def task(
    ident: str,
    kind: str,
    contract: str,
    block: str,
    priority: str = "P1",
    status: str = "PENDING",
    dependencies: list[str] | None = None,
    next_action: str = "",
) -> dict:
    return {
        "id": ident,
        "kind": kind,
        "priority": priority,
        "status": status,
        "dependencies": dependencies or [],
        "attempts": 0,
        "contract": contract,
        "weight_block": block,
        "implementation": [],
        "evidence": [],
        "verification": [],
        "blocker": None,
        "next_action": next_action or (
            "Localizar la implementación y su consumidor productivo, comprobar el "
            "contrato cruzado, ejecutar una prueba real en HEAD y registrar evidencia."
        ),
    }


def defect_tasks() -> list[dict]:
    p0 = "P0"
    return [
        task(
            "INF-01", "infrastructure",
            "Persistir mandato, backlog, estado, evidencia y checkpoint reanudables.",
            "SCI-12", p0, "IN_PROGRESS",
            next_action="Crear los artefactos persistentes y validarlos con el gate.",
        ),
        task(
            "INF-02", "infrastructure",
            "Generar y mantener las 170 filas activas desde el anexo verificado.",
            "SCI-12", p0, "IN_PROGRESS",
            next_action="Ejecutar tools/sci_r3_matrices.py init y render.",
        ),
        task(
            "INF-03", "infrastructure",
            "Gate terminal independiente con pruebas de cierre inválido.",
            "SCI-12", p0, "PENDING",
            next_action="Implementar tools/sci_r3_terminal_gate.py y sus pruebas.",
        ),
        task(
            "INF-04", "infrastructure",
            "Supervisor externo reanudable con lock, backoff y detección de estancamiento.",
            "SCI-12", p0, "PENDING",
            next_action="Implementar tools/sci_r3_supervisor.py y probarlo con casos simulados.",
        ),
        task(
            "INF-05", "infrastructure",
            "Matriz adversarial >=120 escenarios con evidencia por fila.",
            "SCI-12", p0, "IN_PROGRESS",
            next_action="Sembrar la matriz canónica y ejecutar los escenarios aplicables.",
        ),
        task(
            "INF-06", "infrastructure",
            "Conciliar 75 adaptaciones UI9 y 44 Mega Wave sin muestreo terminal.",
            "SCI-02", p0, "PENDING",
            next_action="Clasificar cada adaptación con blob original, integrado y actual.",
        ),
        task(
            "INF-07", "infrastructure",
            "Auditoría final independiente con evidencia PASS en el SHA de código.",
            "SCI-12", p0, "PENDING",
            next_action="Ejecutar revisión independiente read-only y registrar evidencia.",
        ),
        task(
            "MW-UI9-11", "defect",
            "El rechazo de recuperación sensible no se reporta como éxito.",
            "SCI-05", p0, "VERIFYING", ["INF-01"],
            next_action="Revalidar SensitivePlayOutcome y LocalPlayAdmission en HEAD final.",
        ),
        task(
            "MW-UI9-12", "defect",
            "Revalidar autoridad tras Pause observable y antes de setMediaItems.",
            "SCI-03", p0, "VERIFYING", ["INF-01"],
            next_action="Revalidar authorityLostAfterPauseNeverMutatesMediaItems en HEAD final.",
        ),
        task(
            "MW-UI9-13", "defect",
            "Origen explícito de submit a través de commit, transport y AudioController.",
            "SCI-03", p0, "VERIFYING", ["INF-01"],
            next_action="Revalidar la propagación de origen en HEAD final.",
        ),
        task(
            "MW-UI9-14", "defect",
            "Invalidación externa proporcional: solo reemplazo/retirada activos.",
            "SCI-05", p0, "VERIFYING", ["INF-01"],
            next_action="Revalidar la matriz proporcional en HEAD final.",
        ),
        task(
            "MW-UI9-15", "defect",
            "Gate MediaSession compuesto falla cerrado sin bindings de autoridad.",
            "SCI-04", p0, "VERIFYING", ["INF-01"],
            next_action="Revalidar el gate compuesto en HEAD final.",
        ),
        task(
            "MW-UI9-16", "defect",
            "RecoveryPending end-to-end: identidad de transacción, ciclo terminal y "
            "propagación sin conversión prematura a Boolean.",
            "SCI-05", p0, "IN_PROGRESS", ["INF-01"],
            next_action="Completar el resultado de ejecución real y propagarlo a AudioController y PlaybackSessionManager.",
        ),
        task(
            "MW-UI9-17", "defect",
            "Eliminar Handled ambiguo: una transición exclusiva no acredita propiedad "
            "del nuevo comando; exigir identidad correlacionada y rechazar incompatibles.",
            "SCI-03", p0, "PENDING", ["MW-UI9-16"],
            next_action="Inventariar usbResumeInProgress/exclusiveLabTransition y sustituirlos por identidad de recuperación.",
        ),
        task(
            "MW-UI9-18", "defect",
            "Separar cola instalada de autorización acústica; Play rechazado no invalida "
            "la cola ni provoca error de identidad musical.",
            "SCI-03", p0, "PENDING", ["MW-UI9-16"],
            next_action="Propagar UI9InstallOutcome y cubrir nueva acción humana, revocación y concurrencia.",
        ),
        task(
            "MW-UI9-19", "defect",
            "Handoff: separar preparación, transferencia, autoridad musical y "
            "consentimiento acústico; no adquirir Play con IN_APP_UI_BUTTON.",
            "SCI-10", p0, "PENDING", ["MW-UI9-16"],
            next_action="Auditar prepareQueueForHandoff y PlaybackSessionManager con pruebas de integración.",
        ),
        task(
            "MW-UI9-20", "defect",
            "Superficie completa de mutaciones externas y CUE con invalidación "
            "proporcional y sin heredar consentimiento.",
            "SCI-06", p0, "PENDING", ["INF-01"],
            next_action="Auditar UI9ExternalQueueAuthority/UI9SessionPlayer y toda la matriz de mutaciones.",
        ),
    ]


def build_backlog(root: Path = ROOT) -> dict:
    annex = parse_annex(root)
    tasks: list[dict] = defect_tasks()
    for row in annex["touch"]:
        tasks.append(task(row["id"], "criterion", row["description"], touch_block(row["id"]),
                          "P0" if row["id"] in {"TOUCH-15", "TOUCH-16", "TOUCH-21", "TOUCH-22",
                                                "TOUCH-23", "TOUCH-41", "TOUCH-42", "TOUCH-43",
                                                "TOUCH-45", "TOUCH-46", "TOUCH-47", "TOUCH-48",
                                                "TOUCH-49", "TOUCH-50"} else "P1"))
    for row in annex["vis"]:
        tasks.append(task(row["id"], "criterion",
                          f"{row['description']} — {row['preparation']}", "SCI-08"))
    for row in annex["mega_wave"]:
        tasks.append(task(row["id"], "criterion", row["description"], mega_block(row["id"])))
    ids = [entry["id"] for entry in tasks]
    if len(ids) != len(set(ids)):
        raise SystemExit("duplicate task ids generated")
    return {
        "sprint": "SCI-R3",
        "revision": 1,
        "branch": "fix/sci-r1-unified-playback-authority",
        "pr": 37,
        "master": "425a22074d4e5c550791470930269f0eca379ae5",
        "annex": {
            "path": "docs/development/super-cross-integration/SCI_R3_CRITERIOS_ORIGINALES.md",
            "sha256": annex["annex_sha256"],
        },
        "denominators": DENOMINATORS,
        "sci_weights": SCI_BLOCKS,
        "allowed_statuses": list(ALLOWED_STATUSES),
        "tasks": tasks,
        "adaptations": {
            "status": "PENDING",
            "ui9_total": DENOMINATORS["adaptations_ui9"],
            "mega_wave_total": DENOMINATORS["adaptations_mega_wave"],
            "shared_deduplicated": None,
            "classified": 0,
            "records": [],
            "source": "docs/development/super-cross-integration/SCI_ADAPTED_FILES_AUDIT.md",
            "limitation": "Las listas históricas por archivo no están en el repositorio; "
                          "las filas deben reconstruirse desde los commits históricos y "
                          "no inventarse.",
        },
        "scenarios": {
            "minimum": DENOMINATORS["scenarios_minimum"],
            "matrix": "docs/development/super-cross-integration/SCI_R3_ADVERSARIAL_MATRIX.json",
        },
    }


def status_es(status: str) -> str:
    return {
        "PENDING": "UNVERIFIED",
        "IN_PROGRESS": "IN_PROGRESS",
        "IMPLEMENTED": "IMPLEMENTED",
        "VERIFYING": "VERIFYING",
        "VERIFIED": "VERIFIED",
        "FAILED": "FAILED",
        "REOPENED": "REOPENED",
        "BLOCKED_EXTERNAL": "BLOCKED_EXTERNAL",
    }[status]


def _escape(text: str) -> str:
    return text.replace("|", "\\|").replace("\n", " ")


def render_traceability(backlog: dict, root: Path = ROOT) -> str:
    annex = parse_annex(root)
    descriptions = {row["id"]: row for row in annex["touch"] + annex["vis"] + annex["mega_wave"]}
    by_status: dict[str, int] = {}
    rows: list[str] = []
    for entry in backlog["tasks"]:
        if entry.get("kind") != "criterion":
            continue
        by_status[entry["status"]] = by_status.get(entry["status"], 0) + 1
        description = descriptions[entry["id"]]["description"]
        if entry["id"].startswith("VIS-"):
            description = f"{description} — {descriptions[entry['id']]['preparation']}"
        evidence = "<br>".join(entry["evidence"]) if entry["evidence"] else "—"
        productive = "<br>".join(entry["implementation"]) if entry["implementation"] else "POR LOCALIZAR"
        rows.append(
            "| {id} | {desc} | POR AUDITAR | ANEXO SCI-R3 | {prod} | POR VERIFICAR | POR VERIFICAR | "
            "{ev} | {status} | NO EJECUTADO | {limitation} |".format(
                id=entry["id"],
                desc=_escape(description),
                prod=_escape(productive),
                ev=_escape(evidence),
                status=status_es(entry["status"]),
                limitation=_escape(entry["blocker"] or "—"),
            )
        )
    deferred_rows = [
        f"| {row['id']} | {_escape(row['description'])} | DIFERIDO HISTÓRICO | ANEXO SCI-R3 | — | — | — | — | DEFERRED | NO EJECUTADO | Fuera del denominador activo |"
        for row in annex["deferred"]
    ]
    counts = annex["counts"]
    summary = " · ".join(f"{key}: {value}" for key, value in sorted(by_status.items()))
    header = f"""# SCI original criteria traceability

Generated from `SCI_R3_CRITERIOS_ORIGINALES.md`
(SHA-256 `{annex['annex_sha256']}`) and `SCI_R3_BACKLOG.json`.

Active denominator: **{counts['criteria_active']}** criteria —
{counts['touch_active']} TOUCH + {counts['vis_active']} VIS + {counts['mega_wave_active']} Mega Wave.
TOUCH-38 and TOUCH-44 remain deferred and are listed separately; VIS-06 and
VIS-08 are excluded because those alternatives were not selected.

Status summary: {summary or 'none'}.

A criterion is `VERIFIED` only with a productive consumer, an executed test or
audit recorded against an ancestor commit of HEAD, and no invalidating later
change. File existence, a generic suite, or an annex description is not
verification.

| ID | Descripción original | Alcance original | Blob/referencia | Archivo productivo vigente | Consumidor alcanzable | Contrato cruzado | Pruebas/resultados (SHA) | Estado software | Estado instrumentado/físico | Limitación |
|---|---|---|---|---|---|---|---|---|---|---|
"""
    deferred_header = """

## Deferred historical rows (not part of the active denominator)

| ID | Descripción original | Alcance | Blob/referencia | Archivo productivo | Consumidor | Contrato | Pruebas | Estado | Instrumentado/físico | Limitación |
|---|---|---|---|---|---|---|---|---|---|---|
"""
    return header + "\n".join(rows) + "\n" + deferred_header + "\n".join(deferred_rows) + "\n"


def load_backlog(root: Path = ROOT) -> dict:
    return json.loads((docs_dir(root) / "SCI_R3_BACKLOG.json").read_text(encoding="utf-8"))


def validate_backlog(backlog: dict) -> list[str]:
    errors: list[str] = []
    if backlog.get("sprint") != "SCI-R3":
        errors.append("sprint must be SCI-R3")
    if backlog.get("denominators") != DENOMINATORS:
        errors.append("frozen denominators were modified")
    tasks = backlog.get("tasks", [])
    ids = [entry.get("id") for entry in tasks]
    if len(ids) != len(set(ids)):
        errors.append("duplicate task ids")
    known = set(ids)
    for entry in tasks:
        if entry.get("status") not in ALLOWED_STATUSES:
            errors.append(f"{entry.get('id')}: invalid status {entry.get('status')!r}")
        for dependency in entry.get("dependencies", []):
            if dependency not in known:
                errors.append(f"{entry.get('id')}: unknown dependency {dependency}")
        if not entry.get("contract"):
            errors.append(f"{entry.get('id')}: empty contract")
    criteria = [entry for entry in tasks if entry.get("kind") == "criterion"]
    touch = [entry for entry in criteria if entry["id"].startswith("TOUCH-")]
    vis = [entry for entry in criteria if entry["id"].startswith("VIS-")]
    mega = [entry for entry in criteria if entry["id"] not in {row["id"] for row in touch + vis}]
    counts = (len(criteria), len(touch), len(vis), len(mega))
    if counts != (170, 68, 10, 92):
        errors.append(f"active denominator is {counts}, expected (170, 68, 10, 92)")
    graph = {entry["id"]: [dep for dep in entry.get("dependencies", []) if dep in known]
             for entry in tasks}
    visiting: set[str] = set()
    visited: set[str] = set()

    def visit(node: str) -> bool:
        if node in visiting:
            return False
        if node in visited:
            return True
        visiting.add(node)
        for dependency in graph.get(node, []):
            if not visit(dependency):
                return False
        visiting.remove(node)
        visited.add(node)
        return True

    for node in graph:
        if not visit(node):
            errors.append(f"dependency cycle involving {node}")
            break
    return errors


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("command", choices=("init", "render", "check"))
    parser.add_argument("--force", action="store_true", help="overwrite the backlog on init")
    args = parser.parse_args()

    if args.command == "init":
        if BACKLOG.exists() and not args.force:
            print(f"refusing to overwrite {BACKLOG}; use --force only for a deliberate reset")
            return 2
        backlog = build_backlog()
        errors = validate_backlog(backlog)
        if errors:
            print("\n".join(errors))
            return 2
        (docs_dir() / "SCI_R3_BACKLOG.json").write_text(json.dumps(backlog, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        (docs_dir() / "SCI_ORIGINAL_CRITERIA_TRACEABILITY.md").write_text(render_traceability(backlog), encoding="utf-8")
        print(f"backlog: {len(backlog['tasks'])} tasks; criteria: 170; traceability rendered")
        return 0

    backlog = load_backlog()
    errors = validate_backlog(backlog)
    if errors:
        print("\n".join(errors))
        return 2
    if args.command == "render":
        target = docs_dir() / "SCI_ORIGINAL_CRITERIA_TRACEABILITY.md"
        target.write_text(render_traceability(backlog), encoding="utf-8")
        print(f"rendered {target}")
        return 0
    expected = render_traceability(backlog)
    target = docs_dir() / "SCI_ORIGINAL_CRITERIA_TRACEABILITY.md"
    actual = target.read_text(encoding="utf-8") if target.exists() else ""
    if expected.strip() != actual.strip():
        print("traceability matrix is stale; run tools/sci_r3_matrices.py render")
        return 2
    print("backlog and traceability matrix are consistent")
    return 0


if __name__ == "__main__":
    sys.exit(main())
