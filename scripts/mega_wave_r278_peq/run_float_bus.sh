#!/usr/bin/env bash
set -Eeuo pipefail
ROOT=$(cd "$(dirname "$0")/../.." && pwd)
BASE_ROOT=${BASE_ROOT:-$ROOT}
WORK=$(mktemp -d); trap 'rm -rf "$WORK"' EXIT
KOTLINC=${KOTLINC:-kotlinc}
KHOME=$(cd "$(dirname "$(readlink -f "$(command -v "$KOTLINC")")")/.." && pwd)
COROUTINES=${COROUTINES_JAR:-$KHOME/lib/kotlinx-coroutines-core-jvm.jar}
P="$ROOT/player/src/main/java/org/michimusic/player"
B="$BASE_ROOT/player/src/main/java/org/michimusic/player"
D="$P/wave2"
T="$ROOT/scripts/mega_wave_r278_peq"
"$KOTLINC" -J-Xmx768m -cp "$COROUTINES" "$B/HeadphoneProfileStore.kt" "$B/HeadphonePeqAudioProcessor.kt" "$B/HeadphonePeqReceiptPolicy.kt" \
 "$P/HeadphoneOpraProfile.kt" "$D/OpraCatalogRecords.kt" "$D/Wave2OpraAttributionPolicy.kt" "$D/Wave2DspPoliciesAndOracle.kt" "$D/Wave2TransientHeadroomBound.kt" "$D/Wave2PeqResponseEstimator.kt" \
 "$D/Wave2OptionalPcmSrcAudioProcessor.kt" "$D/Wave2SincPcmResampler.kt" "$D/Wave2CrossfeedAudioProcessor.kt" "$D/Wave2CrossfeedKernel.kt" "$D/Wave2FinalPcmQuantizer.kt" "$D/Wave2TpdfQuantizer.kt" \
 "$BASE_ROOT/app/src/main/java/org/michimusic/mobile/ui/components/PeqResponseModel.kt" "$D/Wave2LocalFloatDspAudioProcessor.kt" "$D/Wave2LocalDspUpstream.kt" "$T/"*Stub.kt "$T/RunR2726FloatBus.kt" "$T/RunR2731SrcBus.kt" "$T/RunR2731Transient.kt" "$T/Run.kt" "$T/RunR2710Readback.kt" "$T/RunR2720.kt" "$T/RunR279.kt" -d "$WORK/test.jar"
for main in RunR2731SrcBus RunR2731Transient RunR2726FloatBus Run RunR2710Readback RunR2720 RunR279; do
 kotlin -cp "$WORK/test.jar:$COROUTINES" "org.michimusic.player.${main}Kt"
done
BASE_ROOT="$BASE_ROOT" bash "$ROOT/scripts/mega_wave_r2740_dsp/run.sh"
