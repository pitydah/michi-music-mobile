#!/usr/bin/env python3
"""Validate Mega Wave cumulative patch scope against an explicitly reviewed path inventory.

This check is structural ONLY: PASS is not Android E2E, build, or physical DAC proof.
No modifications to GitHub, the checkout, or the patch.
"""
from __future__ import annotations

import argparse
from pathlib import Path
import re
import sys

BASE = "ac3e5b6e4a17979bb03380e9e7511bf56dc4c315"
ROOT = Path(__file__).resolve().parents[1]
MANIFEST = ROOT / "scripts" / "mega_wave_audio_scope_manifest.txt"
HEADER = re.compile(r"^diff --git a/([^\n]+) b/([^\n]+)$", re.MULTILINE)
FORBIDDEN_SEGMENTS = (
    "artist", "enrichment", "biography", "lyrics", "coverart", "artwork",
    "editorial", "tagwriter", "tag-editor", "recommendations", "scraper",
)


def good_path(value: str) -> bool:
    return (
        value != ""
        and not value.startswith("/")
        and not value.startswith("./")
        and "\\" not in value
        and all(part not in ("", ".", "..") for part in value.split("/"))
    )


def validate(patch_path: Path) -> int:
    if not patch_path.is_file():
        print("FAIL: patch file not found", file=sys.stderr)
        return 2
    if not MANIFEST.is_file():
        print("FAIL: reviewed scope manifest missing", file=sys.stderr)
        return 2
    expected = [s.strip() for s in MANIFEST.read_text(encoding="utf-8").splitlines()
                if s.strip() and not s.lstrip().startswith("#")]
    if len(expected) != len(set(expected)) or any(not good_path(s) for s in expected):
        print("FAIL: scope manifest malformed or contains duplicate paths", file=sys.stderr)
        return 2
    content = patch_path.read_text(encoding="utf-8")
    entries = HEADER.findall(content)
    if not entries:
        print("FAIL: patch has no diff entries", file=sys.stderr)
        return 2
    if any(a != b or not good_path(a) for a, b in entries):
        print("FAIL: path rename, path traversal, or malformed diff header", file=sys.stderr)
        return 2
    actual = [a for a, _ in entries]
    if len(actual) != len(set(actual)):
        print("FAIL: duplicate patch entry", file=sys.stderr)
        return 2
    missing = sorted(set(expected) - set(actual))
    unexpected = sorted(set(actual) - set(expected))
    outside = [p for p in actual if any(s in p.lower() for s in FORBIDDEN_SEGMENTS)]
    if missing or unexpected or outside:
        if missing:
            print("FAIL: listed in reviewed scope but missing from patch: " + ", ".join(missing), file=sys.stderr)
        if unexpected:
            print("FAIL: outside current reviewed audio scope: " + ", ".join(unexpected), file=sys.stderr)
        if outside:
            print("FAIL: editorial enrichment path in audio patch: " + ", ".join(outside), file=sys.stderr)
        return 1
    if actual != sorted(actual):
        print("FAIL: patch entries not sorted (canonical cumulative order required)", file=sys.stderr)
        return 1
    print(f"MEGA_WAVE_AUDIO_SCOPE=PASS files={len(actual)} base={BASE} "
          "no_editorial_paths=true (structural-only; NOT_E2E)")
    return 0


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("patch", type=Path, help="Full cumulative Mega Wave audio patch file")
    args = parser.parse_args()
    return validate(args.patch)


if __name__ == "__main__":
    raise SystemExit(main())
