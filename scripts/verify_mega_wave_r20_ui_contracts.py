#!/usr/bin/env python3
"""R20 static UI regression contracts (not a Compose/E2E substitute)."""
from pathlib import Path
import re
import sys

ROOT = Path(__file__).resolve().parents[1]
SOURCE = ROOT / "app/src/main/java/org/michimusic/mobile/ui/components/SignalTruthMobileSheet.kt"
REVIEW = ROOT / "docs/audio/MEGA_WAVE_RESEARCH_REVIEW_R20.md"


def validate() -> int:
    try:
        content = SOURCE.read_text(encoding="utf-8")
        review = REVIEW.read_text(encoding="utf-8")
    except OSError as exc:
        print(f"FAIL: required source missing: {exc}", file=sys.stderr)
        return 2
    # A Compose cache must observe *every* property read inside its computation.
    key = re.search(r"val provenanceItems\s*=\s*remember\(([^)]*)\)\s*\{", content)
    if key is None or "streamSelectedBySession" not in key.group(1):
        print("FAIL: provenance cache ignores active stream selector", file=sys.stderr)
        return 1
    # Bound the check to the specific route overview's uncertainty message.
    certainty = re.search(r"Text\(\s*certainty\s*,(?P<body>.*?)\n\s*\)", content, re.S)
    if not certainty or "maxLines" in certainty.group('body') or "TextOverflow.Ellipsis" in certainty.group('body'):
        print("FAIL: route certainty is missing or truncated", file=sys.stderr)
        return 1
    if "1.10.1" not in review or "NO-GO" not in review or "1.9.0" not in review:
        print("FAIL: external research caveats missing", file=sys.stderr)
        return 1
    print("MEGA_WAVE_R20_UI_CONTRACTS=PASS static_only=true E2E=NOT_RUN")
    return 0


if __name__ == "__main__":
    raise SystemExit(validate())
