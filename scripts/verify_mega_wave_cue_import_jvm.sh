#!/usr/bin/env bash
# Production single-file CUE admission policy, not Android/Compose instrumentation.
set -Eeuo pipefail
ROOT="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd -P)"
command -v kotlinc >/dev/null && command -v kotlin >/dev/null || { echo 'MEGA_WAVE_CUE_IMPORT_JVM=BLOCKED'; exit 3; }
TMP="$(mktemp -d)"; trap 'rm -rf -- "$TMP"' EXIT
kotlinc \
 "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2CueSheetParser.kt" \
 "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2CueProgram.kt" \
 "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2CueImportPolicy.kt" \
 "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2SavedCueProgram.kt" \
 "$ROOT/scripts/mega-wave-jvm/RunSavedCue.kt" \
 "$ROOT/player/src/test/java/org/michimusic/player/wave2/Wave2CueImportPolicyTest.kt" \
 "$ROOT/player/src/test/java/org/michimusic/player/wave2/Wave2CueExternalPickerTest.kt" \
 "$ROOT/scripts/mega-wave-usb-recovery-jvm/JunitStubs.kt" \
 "$ROOT/scripts/mega-wave-jvm/RunCueImport.kt" \
 -d "$TMP/cue-import.jar"
kotlin -cp "$TMP/cue-import.jar" org.michimusic.player.wave2.RunCueImportKt
kotlin -cp "$TMP/cue-import.jar" org.michimusic.player.wave2.RunSavedCueKt
