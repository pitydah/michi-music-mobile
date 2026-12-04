#!/usr/bin/env bash
set -euo pipefail
ROOT=$(cd "$(dirname "$0")/../.." && pwd)
WORK=$(mktemp -d); trap 'rm -rf "$WORK"' EXIT
P="$ROOT/player/src/main/java/org/michimusic/player"
A="$ROOT/app/src/main/java/org/michimusic/mobile/playback"
S="$ROOT/scripts/mega_wave_r278_peq"
"${KOTLINC:-kotlinc}" "$P/ReplayGainAudioProcessor.kt" "$P/wave2/Wave2LocalDspUpstream.kt" "$P/wave2/Wave2StageOwnerFence.kt" "$P/ReplayGainRenderEvidence.kt" "$P/ReplayGainGainRamp.kt" "$P/ReplayGainMode.kt" \
 "$A/SignalTruthEditorsReadbackCoordinator.kt" "$A/SignalTruthReadAfterWritePolicy.kt" \
 "$S/Media3AudioStub.kt" "$S/Media3CStub.kt" "$S/Media3AnnotationStub.kt" "$S/Media3UnstableStub.kt" "$S/SystemClockStub.kt" \
 "$ROOT/scripts/mega_wave_r2721_rg/TrackStub.kt" "$ROOT/scripts/mega_wave_r2721_rg/Run.kt" -include-runtime -d "$WORK/test.jar"
java -jar "$WORK/test.jar"
