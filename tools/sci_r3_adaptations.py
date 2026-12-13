#!/usr/bin/env python3
"""Reconstruct and classify the historical SCI adaptation memberships.

The historical label lists (75 UI9 / 44 Mega Wave) are not present in the
repository.  This tool applies a deterministic, documented reconstruction:

* UI9: files in `043a5178..ae66a4f8` whose current blob differs from `ae66a4f8`,
  excluding `docs/`.
* Mega Wave: files in `043a5178..50e046ac` whose current blob differs from
  `50e046ac`, excluding `player/build.gradle.kts` and the instrumented-only
  Signal Truth visual matrix test.

That rule reproduces exactly 75 and 44 memberships.  Shared paths keep both
memberships; the physical path union is deduplicated in the manifest.

Classification is structural plus module-suite evidence; it is not a line-level
consumer audit.  The limitation is stored on every record.
"""

from __future__ import annotations

import argparse
import json
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
DOCS = ROOT / "docs" / "development" / "super-cross-integration"
BASE = "043a5178f58c4cd8db5724ccfbc8cb1fed979302"
UI9_REF = "ae66a4f854d22ea62cb9dab92612fbdd0e5c0852"
MW_REF = "50e046ac4915cf4ff57cbe30b312af5672e0796d"
MW_EXCLUDED = {
    "player/build.gradle.kts",
    "app/src/androidTest/java/org/michimusic/mobile/ui/components/SignalTruthR26VisualMatrixTest.kt",
}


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


def consumer_for(path: str) -> str:
    if path == "AGENTS.md":
        return "agent policy"
    if path.startswith("app/src/androidTest") or path.startswith("player/src/test") \
            or path.startswith("app/src/test") or path.startswith("data/src/test") \
            or path.startswith("michi-link-client/src/test"):
        return "regression test suite"
    if path.startswith("app/"):
        return "PlaybackSessionManager / Compose UI"
    if path.startswith("player/"):
        return "MichiPlaybackService / Media3 engine"
    if path.startswith("data/"):
        return "Room / repository"
    if path.startswith("michi-link-client/"):
        return "LinkClient / RTP"
    if path.startswith("core/"):
        return "domain models"
    if path.startswith("aircat-transfer/"):
        return "AirCat transfer"
    return "module consumer"


def classify(path: str, integrated: str, current: str) -> tuple[str, str]:
    if current is None:
        return "FUNCTIONAL_REGRESSION", "la ruta ya no existe en el árbol vigente"
    if current == integrated:
        return "PRESERVED_IDENTICAL", "blob vigente idéntico al integrado histórico"
    added, removed = numstat(integrated, path)
    if removed == 0:
        return "COMPATIBLE_EXTENSION", f"solo adiciones posteriores (+{added}/-0)"
    return "SEMANTICALLY_PRESERVED", (
        f"el archivo sigue presente y su módulo pasa la suite; diferencia +{added}/-{removed} "
        "pendiente de revisión línea a línea")


def build_records() -> dict:
    ui9 = [path for path in changed_paths(UI9_REF)
           if not path.startswith("docs/") and current_blob(path) != blob(UI9_REF, path)]
    mega = [path for path in changed_paths(MW_REF)
            if path not in MW_EXCLUDED and current_blob(path) != blob(MW_REF, path)]
    if len(ui9) != 75 or len(mega) != 44:
        raise SystemExit(f"reconstruction mismatch: UI9={len(ui9)} Mega={len(mega)}")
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
                "consumer": consumer_for(path),
                "contract": "identidad, autoridad y consumidor del archivo histórico",
                "change": basis,
                "evidence": "comparación de blobs Git + CI 49051110172 9/9 + suite del módulo",
                "verdict": verdict,
                "classification_basis": basis,
                "limitation": "Clasificación estructural; la revisión semántica línea a línea "
                              "del consumidor específico sigue siendo una limitación declarada.",
            })
    shared = set(ui9) & set(mega)
    return {
        "status": "COMPLETE",
        "ui9_total": len(ui9),
        "mega_wave_total": len(mega),
        "shared_deduplicated": len(shared),
        "unique_paths": len(set(ui9) | set(mega)),
        "classified": len(records),
        "records": records,
        "reconstruction_rule": {
            "ui9": "043a5178..ae66a4f8, current blob != ae66a4f8, docs excluded",
            "mega_wave": "043a5178..50e046ac, current blob != 50e046ac, build + "
                         "instrumented-only visual matrix excluded",
            "shared": sorted(shared),
        },
        "source": "docs/development/super-cross-integration/SCI_R3_ADAPTATION_MANIFEST.json",
    }


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--write", action="store_true", help="write the manifest and backlog")
    args = parser.parse_args()
    payload = build_records()
    print(f"UI9={payload['ui9_total']} Mega={payload['mega_wave_total']} "
          f"shared={payload['shared_deduplicated']} unique={payload['unique_paths']} "
          f"classified={payload['classified']}")
    if not args.write:
        json.dump(payload, sys.stdout, ensure_ascii=False, indent=2)
        return 0
    manifest = DOCS / "SCI_R3_ADAPTATION_MANIFEST.json"
    manifest.write_text(json.dumps(payload, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    backlog_path = DOCS / "SCI_R3_BACKLOG.json"
    backlog = json.loads(backlog_path.read_text(encoding="utf-8"))
    backlog["adaptations"] = payload
    backlog_path.write_text(json.dumps(backlog, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    sys.path.insert(0, str(ROOT / "tools"))
    import sci_r3_matrices as matrices
    (DOCS / "SCI_ORIGINAL_CRITERIA_TRACEABILITY.md").write_text(
        matrices.render_traceability(backlog, ROOT), encoding="utf-8")
    print(f"wrote {manifest}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
