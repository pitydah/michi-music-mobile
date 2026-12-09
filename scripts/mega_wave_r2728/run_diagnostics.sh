#!/usr/bin/env bash
set -Eeuo pipefail
ROOT=$(cd "$(dirname "$0")/../.." && pwd)
TMP=$(mktemp -d); trap 'rm -rf "$TMP"' EXIT
C="$ROOT/core/src/main/java/org/michimusic/core"
S="$ROOT/scripts/mega-wave-r26-jvm"
kotlinc "$S/SerializationStub.kt" "$S/TestStub.kt" "$S/PostDspModelStub.kt" \
  "$C/models/SignalTruthEvidence.kt" "$C/models/SignalTruthRuntimeEvidenceGate.kt" "$C/models/SignalTruthPlaybackOccurrence.kt" \
  "$C/diagnostics/SignalTruthDiagnosticsExporter.kt" "$C/diagnostics/SignalTruthDiagnosticsRedactor.kt" "$C/diagnostics/SignalTruthDiagnosticsEphemeralSalt.kt" \
  "$ROOT/core/src/test/java/org/michimusic/core/diagnostics/SignalTruthDiagnosticsExporterTest.kt" \
  "$ROOT/scripts/mega_wave_r2728/RunDiagnostics.kt" -d "$TMP/test.jar"
kotlin -cp "$TMP/test.jar" org.michimusic.core.diagnostics.RunDiagnosticsKt
