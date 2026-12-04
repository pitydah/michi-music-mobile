#!/usr/bin/env bash
# Pure Kotlin/JVM CUE multifile authorization by existing LOCAL queue rows.
set -Eeuo pipefail
ROOT="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd -P)"
command -v kotlinc >/dev/null && command -v kotlin >/dev/null || { echo 'CUE_OWNED_QUEUE_JVM=BLOCKED'; exit 3; }
TMP="$(mktemp -d)"; trap 'rm -rf -- "$TMP"' EXIT
kotlinc \
 "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2CueSheetParser.kt" \
 "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2CueProgram.kt" \
 "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2CueSessionReceipt.kt" \
 "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2CueImportPolicy.kt" \
 "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2CueOwnedQueuePolicy.kt" \
 "$ROOT/player/src/test/java/org/michimusic/player/wave2/Wave2CueOwnedQueuePolicyTest.kt" \
 "$ROOT/scripts/mega-wave-usb-recovery-jvm/JunitStubs.kt" \
 "$ROOT/scripts/mega-wave-jvm/RunCueOwnedQueue.kt" \
 -d "$TMP/cue-owned-queue.jar"
kotlin -cp "$TMP/cue-owned-queue.jar" org.michimusic.player.wave2.RunCueOwnedQueueKt
