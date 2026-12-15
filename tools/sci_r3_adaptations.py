#!/usr/bin/env python3
"""Reconstruct and classify the historical SCI adaptation memberships.

The historical label lists (75 UI9 / 44 Mega Wave) are not present in the
repository.  This tool applies a deterministic, documented reconstruction:

* UI9: files in `043a5178..ae66a4f8` whose current blob differs from `ae66a4f8`,
  excluding `docs/` and generated `build/` output.
* Mega Wave: files in `043a5178..50e046ac` whose current blob differs from
  `50e046ac`, excluding `player/build.gradle.kts` and the instrumented-only
  Signal Truth visual matrix test.

That rule reproduces exactly 75 and 44 memberships.  Shared paths keep both
memberships; the physical path union is deduplicated in the manifest.

On top of the structural reconstruction this tool now resolves, file by file and
without sampling, the semantic facts INF-06 requires:

* the file's contract (public/internal declarations, plus wired types for DI
  modules), parsed from the current source;
* a productive consumer chain that ends at an application/service entry point,
  or an explicit documented replacement;
* an executed assertion whose test methods appear as PASS in the module JUnit
  results (instrumented assertions are only claimed as compiled).

The reconciliation lives in ``sci_r3_adaptation_semantics`` and is fail-closed:
if a file has no reachable consumer or no executed assertion, the manifest stays
``PARTIAL`` and the unresolved file is reported instead of being inferred away.
"""

from __future__ import annotations

import argparse
import json
import subprocess
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import sci_r3_adaptation_semantics as semantics  # noqa: E402

ROOT = Path(__file__).resolve().parents[1]
DOCS = ROOT / "docs" / "development" / "super-cross-integration"
BASE = "043a5178f58c4cd8db5724ccfbc8cb1fed979302"
UI9_REF = "ae66a4f854d22ea62cb9dab92612fbdd0e5c0852"
MW_REF = "50e046ac4915cf4ff57cbe30b312af5672e0796d"
# Frozen historical membership snapshot (75 UI9 / 44 Mega Wave). Later fixes
# may touch additional files from the same historical ranges; those do not
# retroactively enlarge the frozen historical denominator. They are reported
# separately as post-snapshot changes and remain covered by CI/evidence.
MEMBERSHIP_REF = "7e361a9384719e3978b1fd447dd8955c360c6f21"
MW_EXCLUDED = {
    "player/build.gradle.kts",
    "app/src/androidTest/java/org/michimusic/mobile/ui/components/SignalTruthR26VisualMatrixTest.kt",
}

# Generated output is not a productive adaptation.  `docs/` was already excluded
# from the historical rule; `build/` is excluded because reports and receipts
# under it change whenever the verification tooling runs and are not part of the
# playback/UI contract being reconciled.
GENERATED_PREFIXES = ("docs/", "build/")


def git(*args: str) -> str:
    proc = subprocess.run(["git", *args], cwd=ROOT, text=True, capture_output=True)
    if proc.returncode != 0:
        raise RuntimeError(f"git {' '.join(args)} failed: {proc.stderr.strip()}")
    return proc.stdout.strip()


def changed_paths(ref: str) -> list[str]:
    return git("diff", "--name-only", f"{BASE}..{ref}").splitlines()


def blob(ref: str, path: str) -> str | None:
    proc = subprocess.run(["git", "rev-parse", f"{ref}:{path}"], cwd=ROOT,
                          text=True, capture_output=True)
    return proc.stdout.strip() if proc.returncode == 0 else None


def current_blob(path: str) -> str | None:
    if not (ROOT / path).exists():
        return None
    return git("hash-object", path)


def numstat(integrated: str, path: str) -> tuple[int, int]:
    if integrated.startswith("ABSENT_"):
        with open(ROOT / path, "rb") as handle:
            return sum(1 for _ in handle), 0
    out = git("diff", "--numstat", integrated, "--", path)
    if not out:
        return 0, 0
    added, removed, _ = out.split("\t", 2)
    return int(added), int(removed)


# Declared adjudications.  A file listed here was superseded by another current
# implementation; the entry is only accepted when the replacement file exists,
# declares the named symbols, is reachable from an entry point and has executed
# unit assertions.  It is never claimed as exercised code.
REPLACEMENTS: dict[str, dict] = {
    "app/src/main/java/org/michimusic/mobile/playback/SignalTruthRtpSessionLedger.kt": {
        "replacement": "app/src/main/java/org/michimusic/mobile/playback/SignalTruthRtpSenderReceipt.kt",
        "symbols": ["SignalTruthRtpSenderReceipt"],
        "rationale": (
            "El ledger RTP del Mega Wave duplica el contrato de remitente que ya "
            "implementa y consume SignalTruthRtpSenderReceipt (sesión, generación, "
            "ssrc, paquetes y TTL de 3 s), usado por SignalTruthMobileSheet y por el "
            "proyector. Su rama de ACK autenticado del receptor no tiene productor y no "
            "se acredita como ejercitada: el código quedó sin consumidor y una limpieza "
            "futura puede retirarlo. Se registra como reemplazo intencional documentado, "
            "no como comportamiento preservado en ejecución."),
    },
    "app/src/main/java/org/michimusic/mobile/ui/screens/UI9PlaylistEditDialog.kt": {
        "replacement": "app/src/main/java/org/michimusic/mobile/ui/components/DialogComponents.kt",
        "symbols": ["RenamePlaylistDialog", "DeletePlaylistDialog",
                    "RemoveTrackFromPlaylistDialog"],
        "rationale": (
            "El diálogo UI9 monolítico fue reemplazado por RenamePlaylistDialog, "
            "DeletePlaylistDialog y RemoveTrackFromPlaylistDialog (las tres mutaciones "
            "que cubría), consumidos por PlaylistDetailScreen y asertados por la suite "
            "de diálogos; el composable original solo lo referencia su propio test, por "
            "lo que no se acredita como UI ejercitada."),
    },
}


def classify(path: str, integrated: str, current: str) -> tuple[str, str]:
    if current is None:
        return "FUNCTIONAL_REGRESSION", "la ruta ya no existe en el árbol vigente"
    if current == integrated:
        return "PRESERVED_IDENTICAL", "blob vigente idéntico al integrado histórico"
    added, removed = numstat(integrated, path)
    if removed == 0:
        return "COMPATIBLE_EXTENSION", f"solo adiciones posteriores (+{added}/-0)"
    return "SEMANTICALLY_PRESERVED", (
        f"el archivo sigue presente; diferencia +{added}/-{removed} reconciliada por "
        "contrato, consumidor alcanzable y aserción ejecutada, sin muestreo")


def _generated(path: str) -> bool:
    return path.startswith(GENERATED_PREFIXES) or "/build/" in path


def build_records() -> dict:
    ui9_history = [path for path in changed_paths(UI9_REF)
                   if not _generated(path)
                   and blob(MEMBERSHIP_REF, path) != blob(UI9_REF, path)]
    mega_history = [path for path in changed_paths(MW_REF)
                    if path not in MW_EXCLUDED and not _generated(path)
                    and blob(MEMBERSHIP_REF, path) != blob(MW_REF, path)]
    if len(ui9_history) != 75 or len(mega_history) != 44:
        raise SystemExit(f"reconstruction mismatch: UI9={len(ui9_history)} Mega={len(mega_history)}")
    ui9_now = [path for path in changed_paths(UI9_REF)
               if not _generated(path) and current_blob(path) != blob(UI9_REF, path)]
    mega_now = [path for path in changed_paths(MW_REF)
                if path not in MW_EXCLUDED and not _generated(path)
                and current_blob(path) != blob(MW_REF, path)]
    ui9 = ui9_history
    mega = mega_history
    records = []
    for membership, paths, ref in (("UI9", ui9, UI9_REF), ("MEGA_WAVE", mega, MW_REF)):
        for path in sorted(paths):
            integrated = blob(ref, path) or "ABSENT_AT_INTEGRATED"
            current = current_blob(path) or "ABSENT_AT_CURRENT"
            original = blob(BASE, path) or "ABSENT_AT_BASE"
            verdict, basis = classify(path, integrated, current)
            records.append({
                "path": path,
                "membership": membership,
                "original_blob": original,
                "integrated_blob": integrated,
                "current_blob": current,
                "change": basis,
                "evidence": "EV-INF-06 (reconciliación semántica por archivo)",
                "verdict": verdict,
                "classification_basis": basis,
            })
    shared = set(ui9) & set(mega)
    return {
        "status": "PARTIAL",
        "ui9_total": len(ui9),
        "mega_wave_total": len(mega),
        "shared_deduplicated": len(shared),
        "unique_paths": len(set(ui9) | set(mega)),
        "classified": len(records),
        "records": records,
        "reconstruction_rule": {
            "ui9": "043a5178..ae66a4f8, blob at frozen membership snapshot != "
                   "ae66a4f8, docs and generated build output excluded",
            "mega_wave": "043a5178..50e046ac, blob at frozen membership snapshot != "
                         "50e046ac, module build script, generated output and "
                         "instrumented-only visual matrix excluded",
            "frozen_membership_ref": MEMBERSHIP_REF,
            "post_snapshot_changes": {
                "ui9": sorted(set(ui9_now) - set(ui9_history)),
                "mega_wave": sorted(set(mega_now) - set(mega_history)),
                "note": "Rutas de los rangos históricos modificadas después del "
                        "snapshot congelado; no amplían el denominador histórico "
                        "75/44 y se validan mediante evidencia de criterio y CI.",
            },
            "shared": sorted(shared),
            "note": "La lista histórica de 75/44 no existe en el repositorio: esta "
                    "regla determinista reconstruye exactamente 75 y 44 en el "
                    "snapshot congelado; los blobs actuales y la reconciliación "
                    "semántica se recalculan en cada ejecución sin reducir el "
                    "denominador. shared_deduplicated=18 es la intersección "
                    "reconstruida por ruta física, no el valor histórico 19 de "
                    "los denominadores.",
        },
        "source": "docs/development/super-cross-integration/SCI_R3_ADAPTATION_MANIFEST.json",
    }


def reconcile_payload(payload: dict, junit_roots: list[str] | None = None) -> dict:
    """Attach per-file semantic facts and decide the manifest status."""
    executed = semantics.parse_junit(ROOT, junit_roots)
    provenance = semantics.junit_provenance(ROOT, executed["roots"])
    outcome = semantics.reconcile(ROOT, payload["records"], executed, REPLACEMENTS)
    for failure in provenance["stale"]:
        outcome.unresolved.append({"path": "<junit>", "reason": failure})
    records = outcome.records
    for record in records:
        record["evidence"] = (
            f"EV-INF-06: {record['consumer_kind']} + aserción "
            f"[{record['assertion']}]")
    payload["records"] = records
    payload["classified"] = len(records)
    payload["status"] = "COMPLETE" if not outcome.unresolved else "PARTIAL"
    passed = sum(1 for result in executed["tests"].values() if result == "PASS")
    failed = sum(1 for result in executed["tests"].values() if result == "FAIL")
    executed_modes: dict[str, int] = {}
    for record in records:
        mode = record.get("assertion_execution") or "UNKNOWN"
        executed_modes[mode] = executed_modes.get(mode, 0) + 1
    payload["semantic_reconciliation"] = {
        "method": "tools/sci_r3_adaptation_semantics.py (contrato, consumidor "
                  "alcanzable y aserción ejecutada; sin muestreo)",
        "executed": {
            "roots": executed["roots"],
            "tasks": executed["tasks"],
            "tests_passed": passed,
            "tests_failed": failed,
            "skipped": len(executed.get("skipped") or []),
            "assertion_modes": executed_modes,
        },
        "provenance": provenance,
        "entry_points": sorted(semantics.SourceIndex(ROOT).entries),
        "unresolved": outcome.unresolved,
        "head": git("rev-parse", "HEAD"),
        "replacements": {path: entry["rationale"] for path, entry in REPLACEMENTS.items()},
    }
    return payload


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--write", action="store_true",
                        help="write the manifest, the backlog adaptations block and the traceability")
    parser.add_argument("--check", action="store_true",
                        help="reconcile and exit non-zero while any adapted file is unresolved")
    parser.add_argument("--junit", action="append", default=None, metavar="DIR",
                        help="module test-results directory (repeatable); default discovers "
                             "<module>/build/test-results/*UnitTest")
    args = parser.parse_args()
    payload = reconcile_payload(build_records(), args.junit)
    semantic = payload["semantic_reconciliation"]
    print(f"UI9={payload['ui9_total']} Mega={payload['mega_wave_total']} "
          f"shared={payload['shared_deduplicated']} unique={payload['unique_paths']} "
          f"classified={payload['classified']} status={payload['status']} "
          f"tests={semantic['executed']['tests_passed']} PASS/"
          f"{semantic['executed']['tests_failed']} FAIL "
          f"fresh={semantic['provenance']['fresh']} "
          f"modes={semantic['executed']['assertion_modes']}")
    for failure in semantic["unresolved"]:
        print(f"  UNRESOLVED {failure['path']}: {failure['reason']}")
    if not args.write and not args.check:
        json.dump(payload, sys.stdout, ensure_ascii=False, indent=2)
        return 0
    if args.check and payload["status"] != "COMPLETE":
        return 1
    if not args.write:
        return 0
    manifest = DOCS / "SCI_R3_ADAPTATION_MANIFEST.json"
    manifest.write_text(json.dumps(payload, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    backlog_path = DOCS / "SCI_R3_BACKLOG.json"
    backlog = json.loads(backlog_path.read_text(encoding="utf-8"))
    backlog["adaptations"] = payload
    backlog_path.write_text(json.dumps(backlog, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    import sci_r3_matrices as matrices
    (DOCS / "SCI_ORIGINAL_CRITERIA_TRACEABILITY.md").write_text(
        matrices.render_traceability(backlog, ROOT), encoding="utf-8")
    print(f"wrote {manifest}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
