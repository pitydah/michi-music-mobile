#!/usr/bin/env bash
# Compile actual PlaybackMediaMetadata and occurrence-owner policy with API-shape stubs.
set -Eeuo pipefail
ROOT="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd -P)"
for exe in kotlinc kotlin mktemp; do command -v "$exe" >/dev/null || { echo "QUEUE_JVM=BLOCKED: $exe" >&2; exit 3; }; done
OUT="$(mktemp -d)"; trap 'rm -rf -- "$OUT"' EXIT
kotlinc \
 "$ROOT"/scripts/signal-truth-evidence-jvm/JunitContract.kt \
 "$ROOT"/scripts/signal-truth-queue-jvm/*.kt \
 "$ROOT"/player/src/main/java/org/michimusic/player/PlaybackMediaMetadata.kt \
 "$ROOT"/player/src/main/java/org/michimusic/player/SignalTruthQueueEntryPolicy.kt \
 "$ROOT"/player/src/main/java/org/michimusic/player/SignalTruthQueueResolutionPolicy.kt \
 "$ROOT"/player/src/main/java/org/michimusic/player/SignalTruthTrackCandidatePolicy.kt \
 "$ROOT"/player/src/test/java/org/michimusic/player/SignalTruthQueueMetadataBridgeTest.kt \
 "$ROOT"/player/src/test/java/org/michimusic/player/SignalTruthQueueResolutionPolicyTest.kt \
 -d "$OUT/queue.jar"
kotlin -cp "$OUT/queue.jar" org.michimusic.player.RunQueueKt
echo 'QUEUE_JVM_SHAPE=PASS (real metadata builder and policy; Android/Media3 SDK NOT_RUN)'
