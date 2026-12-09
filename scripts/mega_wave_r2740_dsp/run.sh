#!/usr/bin/env bash
set -Eeuo pipefail
ROOT=$(cd "$(dirname "$0")/../.." && pwd)
P="$ROOT/player/src/main/java/org/michimusic/player"
B="${BASE_ROOT:-$ROOT}/player/src/main/java/org/michimusic/player"
D="$P/wave2"; S="$ROOT/scripts/mega_wave_r278_peq"; T="$ROOT/scripts/mega_wave_r2740_dsp"
KOTLINC=${KOTLINC:-kotlinc}; KHOME=$(cd "$(dirname "$(readlink -f "$(command -v "$KOTLINC")")")/.." && pwd)
COROUTINES=${COROUTINES_JAR:-$KHOME/lib/kotlinx-coroutines-core-jvm.jar}
WORK=$(mktemp -d); trap 'rm -rf "$WORK"' EXIT
"$KOTLINC" -J-Xmx768m -cp "$COROUTINES" \
 "$B/ReplayGainAudioProcessor.kt" "$B/ReplayGainGainRamp.kt" "$B/ReplayGainRenderEvidence.kt" "$B/ReplayGainMode.kt" "$B/RtpPcmAudioTap.kt" \
 "$B/HeadphoneProfileStore.kt" "$B/HeadphonePeqAudioProcessor.kt" "$B/HeadphonePeqReceiptPolicy.kt" "$P/HeadphoneOpraProfile.kt" "$D/OpraCatalogRecords.kt" "$D/Wave2OpraAttributionPolicy.kt" "$D/Wave2DspPoliciesAndOracle.kt" "$D/Wave2TransientHeadroomBound.kt" \
 "$P/Wave2PlaybackDspUpstream.kt" "$D/Wave2LocalDspUpstream.kt" "$D/Wave2LocalFloatDspAudioProcessor.kt" "$D/Wave2StageOwnerFence.kt" \
 "$D/Wave2CrossfeedAudioProcessor.kt" "$D/Wave2CrossfeedKernel.kt" "$D/Wave2OptionalPcmSrcAudioProcessor.kt" "$D/Wave2SincPcmResampler.kt" "$D/Wave2FinalPcmQuantizer.kt" "$D/Wave2TpdfQuantizer.kt" \
 "$S/"*Stub.kt \
 "$ROOT/scripts/mega_wave_r2721_rg/TrackStub.kt" "$T/PcmFormatStub.kt" "$T/RunUnifiedBus.kt" -d "$WORK/test.jar"
kotlin -cp "$WORK/test.jar:$COROUTINES" org.michimusic.player.RunUnifiedBusKt
