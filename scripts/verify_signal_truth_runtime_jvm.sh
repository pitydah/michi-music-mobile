#!/usr/bin/env bash
# Integration of actual SignalTruthTracker with core v1 gate, using Android/Media3 shape stubs.
set -Eeuo pipefail
ROOT="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd -P)"
for p in kotlinc kotlin mktemp; do command -v "$p" >/dev/null || { echo "RUNTIME_JVM=BLOCKED: missing $p" >&2; exit 3; }; done
OUT="$(mktemp -d)"
trap 'rm -rf -- "$OUT"' EXIT
COROUTINES="${KOTLIN_HOME:-/root/.sdkman/candidates/kotlin/current}/lib/kotlinx-coroutines-core-jvm.jar"
[[ -f "$COROUTINES" ]] || { echo "RUNTIME_JVM=BLOCKED: coroutines JAR missing" >&2; exit 3; }
kotlinc -cp "$COROUTINES" \
  "$ROOT"/scripts/signal-truth-evidence-jvm/{FakeAnnotations,JunitContract}.kt \
  "$ROOT"/scripts/signal-truth-runtime-jvm/*.kt \
  "$ROOT"/core/src/main/java/org/michimusic/core/models/{AudioProcessingModels,SignalTruthEvidence,SignalTruthRuntimeEvidenceGate,SignalTruthPlaybackOccurrence}.kt \
  "$ROOT"/player/src/main/java/org/michimusic/player/SignalTruthTracker.kt \
  "$ROOT"/player/src/main/java/org/michimusic/player/RtpPcmAudioTap.kt \
  "$ROOT"/player/src/main/java/org/michimusic/player/SignalTruthQueueEntryPolicy.kt \
  "$ROOT"/player/src/test/java/org/michimusic/player/SignalTruthRuntimeWiringTest.kt \
  "$ROOT"/player/src/test/java/org/michimusic/player/SignalTruthPcmTapHeartbeatTest.kt \
  "$ROOT"/player/src/test/java/org/michimusic/player/SignalTruthQueueEntryPolicyTest.kt \
  -d "$OUT/runtime.jar"
kotlin -cp "$OUT/runtime.jar:$COROUTINES" org.michimusic.player.RunRuntimeKt
printf '%s\n' 'SIGNAL_TRUTH_RUNTIME_JVM_SHAPE=PASS (real Tracker/gate sources; Android and Gradle NOT_RUN)'
