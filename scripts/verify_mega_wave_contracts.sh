#!/usr/bin/env bash
# Wave2 pure Kotlin contracts only. Not Android/Media3/physical USB certification.
set -Eeuo pipefail
ROOT="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd -P)"
command -v kotlinc >/dev/null && command -v kotlin >/dev/null || { echo 'MEGA_WAVE_W2_JVM=BLOCKED'; exit 3; }
TMP="$(mktemp -d)"; trap 'rm -rf -- "$TMP"' EXIT
kotlinc \
 "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2BackendSelectionPolicy.kt" \
 "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2UsbHostClassifier.kt" \
 "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2CrossfeedKernel.kt" \
 "$ROOT/scripts/mega-wave-jvm/RunMegaWave.kt" \
 -d "$TMP/wave2.jar"
kotlin -cp "$TMP/wave2.jar" org.michimusic.player.wave2.RunMegaWaveKt
