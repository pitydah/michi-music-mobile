#!/usr/bin/env bash
set -Eeuo pipefail
ROOT="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd -P)"
TMP="$(mktemp -d)"; trap 'rm -rf -- "$TMP"' EXIT
P="$ROOT/player/src/main/java/org/michimusic/player"
T="$ROOT/player/src/test/java/org/michimusic/player"
kotlinc "$P/UsbHotplugMediaSessionPlayPolicy.kt" "$P/UsbHotplugRendererRecovery.kt" \
 "$P/Wave2ManualStallRetryPolicy.kt" "$P/Wave2BufferingStallWatchdog.kt" \
 "$T/Wave2R2710StallEvidenceTest.kt" "$T/Wave2R275WiredManualStallTest.kt" "$T/Wave2BufferingStallWatchdogTest.kt" \
 "$ROOT/scripts/mega-wave-r275-jvm/JunitStubs.kt" "$ROOT/scripts/mega-wave-r275-wired/RunR2710.kt" \
 -include-runtime -d "$TMP/stall.jar"
java -jar "$TMP/stall.jar"
python3 "$ROOT/scripts/verify_mega_wave_r275_wired_static.py" "$ROOT"
