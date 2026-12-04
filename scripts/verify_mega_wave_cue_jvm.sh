#!/usr/bin/env bash
# Exercises production CUE parser + verified-owner clipping planner. No Android SDK.
set -Eeuo pipefail
ROOT="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd -P)"
command -v kotlinc >/dev/null && command -v kotlin >/dev/null || { echo 'MEGA_WAVE_CUE_JVM=BLOCKED'; exit 3; }
TMP="$(mktemp -d)"; trap 'rm -rf -- "$TMP"' EXIT
kotlinc \
 "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2CueSheetParser.kt" \
 "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2CueProgram.kt" \
 "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2CueSessionReceipt.kt" \
 "$ROOT/player/src/test/java/org/michimusic/player/wave2/Wave2CueProgramTest.kt" \
 "$ROOT/player/src/test/java/org/michimusic/player/wave2/Wave2CueSessionReceiptTest.kt" \
 "$ROOT/scripts/mega-wave-usb-recovery-jvm/JunitStubs.kt" \
 "$ROOT/scripts/mega-wave-jvm/RunCueProgram.kt" \
 -d "$TMP/cue.jar"
kotlin -cp "$TMP/cue.jar" org.michimusic.player.wave2.RunCueProgramKt
