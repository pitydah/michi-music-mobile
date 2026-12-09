#!/usr/bin/env bash
set -euo pipefail
ROOT=$(cd "$(dirname "$0")/../.." && pwd)
TMP=$(mktemp -d); trap 'rm -rf "$TMP"' EXIT
kotlinc "$ROOT/scripts/mega_wave_r278_peq/Media3CStub.kt" "$ROOT/scripts/mega_wave_r2712_benchmark/"*.kt \
 "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2DspLatencyBenchmark.kt" "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2Android14BitPerfectPolicy.kt" "$ROOT/scripts/mega_wave_r278_peq/ModeStub.kt" -include-runtime -d "$TMP/test.jar"
java -jar "$TMP/test.jar"
