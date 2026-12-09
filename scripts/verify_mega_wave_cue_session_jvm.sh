#!/usr/bin/env bash
# Exercises the exact production CUE Media3 projection with lightweight stubs.
# NOT an Android/Media3 integration test; validates immutable queue and clipping shapes.
set -Eeuo pipefail
ROOT="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd -P)"
command -v kotlinc >/dev/null && command -v kotlin >/dev/null || exit 3
TMP="$(mktemp -d)"; trap 'rm -rf -- "$TMP"' EXIT
javac -d "$TMP/classes" "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2RendererStreamEpoch.java"
kotlinc -cp "$TMP/classes" \
 "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2CueProgram.kt" \
 "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2CueExactPcmWindow.kt" \
 "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2AiffPcm.kt" \
 "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2WavPcm.kt" \
 "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2RawCueGeometry.kt" \
 "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2CueSheetParser.kt" \
 "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2CueSessionReceipt.kt" \
 "$ROOT/player/src/main/java/org/michimusic/player/Wave2CueSessionFactory.kt" \
 "$ROOT/player/src/test/java/org/michimusic/player/Wave2CueSessionFactoryTest.kt" \
 "$ROOT/player/src/main/java/org/michimusic/player/Wave2CueExactMediaSourceFactory.kt" \
 "$ROOT/scripts/mega-wave-cue-session-jvm/"*.kt \
 "$ROOT/scripts/mega-wave-usb-recovery-jvm/JunitStubs.kt" \
 -d "$TMP/cue-session.jar"
kotlin -cp "$TMP/cue-session.jar:$TMP/classes" org.michimusic.player.RunCueSessionKt
