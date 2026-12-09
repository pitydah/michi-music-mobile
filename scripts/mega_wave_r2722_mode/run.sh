#!/usr/bin/env bash
set -euo pipefail
ROOT=$(cd "$(dirname "$0")/../.." && pwd)
WORK=$(mktemp -d); trap 'rm -rf "$WORK"' EXIT
KOTLINC=${KOTLINC:-kotlinc}; COROUTINES=${COROUTINES_JAR:-$(dirname "$(readlink -f "$(command -v "$KOTLINC")")")/../lib/kotlinx-coroutines-core-jvm.jar}
P="$ROOT/player/src/main/java/org/michimusic/player"; A="$ROOT/app/src/main/java/org/michimusic/mobile/playback"; S="$ROOT/scripts/mega_wave_r278_peq"; D="$ROOT/scripts/mega_wave_r2722_mode"
"$KOTLINC" -cp "$COROUTINES" "$P/AudioModeManager.kt" "$P/ReplayGainAudioProcessor.kt" "$P/wave2/Wave2LocalDspUpstream.kt" "$P/wave2/Wave2StageOwnerFence.kt" "$P/ReplayGainRenderEvidence.kt" "$P/ReplayGainGainRamp.kt" "$P/ReplayGainMode.kt" "$A/SignalTruthEditorsReadbackCoordinator.kt" "$A/SignalTruthReadAfterWritePolicy.kt" "$S/Media3AudioStub.kt" "$S/Media3CStub.kt" "$S/Media3AnnotationStub.kt" "$S/Media3UnstableStub.kt" "$S/SystemClockStub.kt" "$S/ContextStub.kt" "$S/MediaStub.kt" "$S/ModeStub.kt" "$ROOT/scripts/mega_wave_r2721_rg/TrackStub.kt" "$D"/*.kt -include-runtime -d "$WORK/test.jar"
java -cp "$WORK/test.jar:$COROUTINES" org.michimusic.player.RunKt
