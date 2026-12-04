#!/usr/bin/env bash
# Offline source-level contract test. Android SDK and real kotlinx.serialization runtime NOT tested.
set -Eeuo pipefail
ROOT="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd -P)"
for program in kotlinc kotlin mktemp; do
    command -v "$program" >/dev/null || { echo "EVIDENCE_JVM=BLOCKED: missing $program" >&2; exit 3; }
done
OUT="$(mktemp -d)"
trap 'rm -rf -- "$OUT"' EXIT
kotlinc \
    "$ROOT"/scripts/signal-truth-evidence-jvm/*.kt \
    "$ROOT/core/src/main/java/org/michimusic/core/models/SignalTruthEvidence.kt" \
    "$ROOT/core/src/main/java/org/michimusic/core/models/AudioProcessingModels.kt" \
    "$ROOT/core/src/main/java/org/michimusic/core/models/SignalTruthRuntimeEvidenceGate.kt" \
    "$ROOT/core/src/main/java/org/michimusic/core/models/SignalTruthPlaybackOccurrence.kt" \
    "$ROOT/core/src/test/java/org/michimusic/core/models/SignalTruthRuntimeEvidenceGateTest.kt" \
    "$ROOT/core/src/test/java/org/michimusic/core/models/SignalTruthEvidenceTest.kt" \
    -d "$OUT/evidence.jar"
kotlin -cp "$OUT/evidence.jar" org.michimusic.core.models.RunEvidenceKt
printf '%s\n' 'EVIDENCE_JVM_SHAPE=PASS (source-level JVM, Android and JSON serialisation NOT executed)'
