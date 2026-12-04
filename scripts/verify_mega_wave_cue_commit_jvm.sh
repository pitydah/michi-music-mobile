#!/usr/bin/env bash
# R9 pure JVM guard: CUE queue exclusivity + service-bound auto-play commitment.
# Exercises production policies, not a second replay engine; requires Kotlin only.
set -Eeuo pipefail
ROOT="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd -P)"
command -v kotlinc >/dev/null && command -v kotlin >/dev/null || { echo "CUE_COMMIT_JVM=BLOCKED_KOTLIN_MISSING"; exit 3; }
TMP="$(mktemp -d)"; trap 'rm -rf -- "$TMP"' EXIT
kotlinc \
 "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2CueProgram.kt" \
 "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2CueSheetParser.kt" \
 "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2CuePersistencePolicy.kt" \
 "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2CueBatchPolicy.kt" \
 "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2CueQueueMutationPolicy.kt" \
 "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2CuePlaybackCommitPolicy.kt" \
 "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2CueMediaSessionEpoch.kt" \
 "$ROOT/player/src/test/java/org/michimusic/player/wave2/Wave2CueQueueMutationPolicyTest.kt" \
 "$ROOT/player/src/test/java/org/michimusic/player/wave2/Wave2CuePlaybackCommitPolicyTest.kt" \
 "$ROOT/player/src/test/java/org/michimusic/player/wave2/Wave2CueMediaSessionEpochTest.kt" \
 "$ROOT/scripts/mega-wave-cue-commit-jvm/RunCueCommit.kt" \
 "$ROOT/scripts/mega-wave-usb-recovery-jvm/JunitStubs.kt" \
 -d "$TMP/cue-commit.jar"
kotlin -cp "$TMP/cue-commit.jar" org.michimusic.player.wave2.RunCueCommitKt
