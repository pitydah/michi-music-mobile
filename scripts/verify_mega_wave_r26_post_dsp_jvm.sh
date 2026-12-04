#!/usr/bin/env bash
set -Eeuo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
command -v kotlinc >/dev/null || { echo 'kotlinc unavailable'; exit 2; }
command -v kotlin >/dev/null || { echo 'kotlin unavailable'; exit 2; }
COROUTINES="${KOTLIN_HOME:-/root/.sdkman/candidates/kotlin/current}/lib/kotlinx-coroutines-core-jvm.jar"
[[ -f "$COROUTINES" ]] || { echo 'coroutines jar unavailable'; exit 2; }
TMP="$(mktemp -d)"; trap 'rm -rf "$TMP"' EXIT
# This is an isolated Kotlin test, NOT an Android/Gradle build; production source
# for gate, evidence policy, observer and stage emitter is compiled unchanged.
kotlinc -cp "$COROUTINES" \
  "$ROOT"/scripts/mega-wave-r26-jvm/*.kt \
  "$ROOT"/core/src/main/java/org/michimusic/core/models/{SignalTruthEvidence,SignalTruthRuntimeEvidenceGate,SignalTruthPlaybackOccurrence}.kt \
  "$ROOT"/core/src/test/java/org/michimusic/core/models/SignalTruthRuntimeEvidenceGateTest.kt \
  "$ROOT"/player/src/main/java/org/michimusic/player/{SignalTruthStageEmitter,Wave2PostDspPcmObserver}.kt \
  "$ROOT"/player/src/test/java/org/michimusic/player/Wave2PostDspPcmObserverTest.kt \
  -d "$TMP/r26.jar"
kotlin -cp "$TMP/r26.jar:$COROUTINES" org.michimusic.player.RunR26Kt
# Verify service-to-consumer wiring, model declarations and the real UI paths.
python3 - "$ROOT" <<'PY'
from pathlib import Path
import sys
root=Path(sys.argv[1])
files={
 'model':root/'core/src/main/java/org/michimusic/core/models/AudioProcessingModels.kt',
 'service':root/'player/src/main/java/org/michimusic/player/MichiPlaybackService.kt',
 'tracker':root/'player/src/main/java/org/michimusic/player/SignalTruthTracker.kt',
 'graph':root/'app/src/main/java/org/michimusic/mobile/playback/SignalTruthGraphProjector.kt',
 'sheet':root/'app/src/main/java/org/michimusic/mobile/ui/components/SignalTruthMobileSheet.kt',
 'gate':root/'core/src/main/java/org/michimusic/core/models/SignalTruthRuntimeEvidenceGate.kt',
}
s={k:p.read_text() for k,p in files.items()}
assert 'val postDspPcmObserved: Boolean = false' in s['model']
assert 'postDspPcmObserver = postDspPcmObserver' in s['service']
assert 'elapsedClockMs = { android.os.SystemClock.elapsedRealtime() }' in s['service']
assert 'SignalTruthEvidenceStage.POST_DSP_PCM' in s['tracker']
assert 'postDspPcmObserved = postDspReceipt != null' in s['tracker']
assert 'postDspReceipt.observedAtElapsedMs, 3_000L' in s['tracker']
assert 'SignalTruthEvidenceStage.POST_DSP_PCM' in s['gate']
assert 'val postDsp = pcm && postDspReceipt != null' in s['gate']
assert 'SignalTruthRuntimeEvidenceGate.filterForVisibleQueue(' in s['sheet']
assert 'SignalTruthGraphProjector.project(' in s['sheet']
assert '"PCM después del DSP"' in s['graph']
assert 'RTP solicitado · envío no observado' in s['graph']
assert 'add("post-dsp-pcm", "main"' in s['graph']
assert 'import org.michimusic.mobile.ui.components.premium.AeroFloatingSurface' in s['sheet']
assert 'SignalTruthVisualPanel(' not in s['sheet']
print('R26_PCM_UI_WIRING=15/15 PASS (source-level, not Android build)')
PY
