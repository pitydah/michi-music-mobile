#!/usr/bin/env bash
# CUE MediaSession batch atomicity; compiles production Kotlin policies.
# No Android runtime, DAOs, filesystems or Media3 devices are required.
set -Eeuo pipefail
ROOT="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd -P)"
command -v kotlinc >/dev/null && command -v kotlin >/dev/null || { echo "CUE_ATOMIC_JVM=BLOCKED_KOTLIN_MISSING"; exit 3; }
TMP="$(mktemp -d)"; trap 'rm -rf -- "$TMP"' EXIT
kotlinc \
 "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2CueProgram.kt" \
 "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2CueSheetParser.kt" \
 "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2CuePersistencePolicy.kt" \
 "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2CueBatchPolicy.kt" \
 "$ROOT/player/src/test/java/org/michimusic/player/wave2/Wave2CueBatchPolicyTest.kt" \
 "$ROOT/scripts/mega-wave-cue-atomic-jvm/RunCueAtomic.kt" \
 "$ROOT/scripts/mega-wave-usb-recovery-jvm/JunitStubs.kt" \
 -d "$TMP/cue-atomic.jar"
kotlin -cp "$TMP/cue-atomic.jar" org.michimusic.player.wave2.RunCueAtomicKt
