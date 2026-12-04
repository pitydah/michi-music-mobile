#!/usr/bin/env bash
# R27.5-WIRED-A: offline tests of production ticket/transaction contracts.
# Does not compile Android, Media3, or certify USB DAC physical playback.
set -Eeuo pipefail
ROOT="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd -P)"
command -v kotlinc >/dev/null && command -v java >/dev/null || exit 3
TMP="$(mktemp -d)"; trap 'rm -rf -- "$TMP"' EXIT
kotlinc \
 "$ROOT/player/src/main/java/org/michimusic/player/UsbHotplugMediaSessionPlayPolicy.kt" \
 "$ROOT/player/src/main/java/org/michimusic/player/UsbHotplugRendererRecovery.kt" \
 "$ROOT/player/src/main/java/org/michimusic/player/Wave2ManualStallRetryPolicy.kt" \
 "$ROOT/player/src/test/java/org/michimusic/player/Wave2R275WiredManualStallTest.kt" \
 "$ROOT/scripts/mega-wave-r275-jvm/JunitStubs.kt" \
 "$ROOT/scripts/mega-wave-r275-wired/RunR275Wired.kt" \
 -include-runtime -d "$TMP/manual-stall.jar"
java -jar "$TMP/manual-stall.jar"

python3 "$ROOT/scripts/verify_mega_wave_r275_wired_static.py" "$ROOT"
