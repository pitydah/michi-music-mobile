#!/usr/bin/env python3
"""Auditor de compliance SBOM, licencias y sabor F-Droid (DT-AUD-025)."""
import re
import hashlib
import argparse
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
FORBIDDEN = [
    (re.compile(r"driver/Felicity|AGPL-3\.0|Affero General Public License|DIRETTA::|Sooloos\.Broker\.Remoting", re.I), "Referencia incompatible por revisar"),
    (re.compile(r"com\.google\.android\.gms|com\.google\.firebase|com\.google\.android\.play", re.I), "Dependencia Play propietaria"),
]
BIN_EXTS = {".so", ".a", ".jar", ".aar", ".dll", ".dylib"}
SKIP_DIRS = {".git", ".gradle", "build", ".idea", "qa_corpus_wave2"}

LEGAL_SHA256 = "5e436ff8ffbb77d8607220e9bce20c8915d860010feeb6c1ebef5a85688e9b39"

def check_opra_assets(root):
    errors = []
    directory = root / "app/src/main/assets/licenses"
    notice = directory / "OPRA-ATTRIBUTION.txt"
    legal = directory / "CC-BY-SA-4.0-LICENSE.txt"
    if not notice.is_file():
        errors.append("MISSING_OPRA_ATTRIBUTION")
    else:
        text = notice.read_text(encoding="utf-8")
        if not all(t in text for t in ("Open Profiles for Revealing Audio", "CC-BY-SA-4.0", "individual original contributor")):
            errors.append("OPRA_ATTRIBUTION_INCOMPLETE")
    if not legal.is_file() or hashlib.sha256(legal.read_bytes()).hexdigest() != LEGAL_SHA256:
        errors.append("CC_BY_SA_LEGALCODE_MISSING_OR_HASH_MISMATCH")
    return errors

def main() -> int:
    parser = argparse.ArgumentParser(description="Static source/assets check; not a resolved dependency SBOM")
    parser.add_argument("--assets-only", action="store_true")
    args = parser.parse_args()
    errors = check_opra_assets(ROOT)
    if args.assets_only:
        for error in errors: print("FAIL:", error)
        if not errors: print("PASS: OPRA assets and pinned legal-code hash only; SBOM NOT_RUN")
        return int(bool(errors))
    for p in ROOT.rglob("*"):
        if any(part in SKIP_DIRS for part in p.parts) or not p.is_file():
            continue
        rel = p.relative_to(ROOT).as_posix()
        if p.suffix.lower() in BIN_EXTS and rel != "gradle/wrapper/gradle-wrapper.jar":
            errors.append(f"[BINARIO] {rel}")
        if p.suffix.lower() in {".kt", ".java", ".c", ".cpp", ".h", ".hpp", ".kts", ".toml", ".gradle"}:
            if p.name == "audit_fdroid_sbom_licenses.py":
                continue
            text = p.read_text(encoding="utf-8", errors="ignore")
            for rx, reason in FORBIDDEN:
                if rx.search(text):
                    # Ignore only explicit Play Store variant source or dependency declarations,
                    # never an entire Gradle file containing a single flavor marker.
                    if reason == "Dependencia Play propietaria":
                        if "/src/playstore/" in "/" + rel.lower():
                            continue
                        matches = [line.strip() for line in text.splitlines() if rx.search(line)]
                        if matches and all(re.match(r"^(?:playstoreImplementation|playstoreRuntimeOnly)\s*[ (]", line) for line in matches):
                            continue
                    errors.append(f"[LICENCIA/FDROID] {rel}: {reason}")
    if errors:
        print("FAIL [DT-AUD-025]:\n" + "\n".join(f" - {e}" for e in errors))
        return 1
    print("PASS [DT-AUD-025]: static source/assets scan only; resolved F-Droid SBOM and license review NOT_RUN.")
    return 0

if __name__ == "__main__":
    sys.exit(main())
