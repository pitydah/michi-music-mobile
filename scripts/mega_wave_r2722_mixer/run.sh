#!/usr/bin/env bash
set -euo pipefail
ROOT=$(cd "$(dirname "$0")/../.." && pwd)
WORK=$(mktemp -d); trap 'rm -rf "$WORK"' EXIT
KOTLINC=${KOTLINC:-kotlinc}; COROUTINES=${COROUTINES_JAR:-$(dirname "$(readlink -f "$(command -v "$KOTLINC")")")/../lib/kotlinx-coroutines-core-jvm.jar}
P="$ROOT/player/src/main/java/org/michimusic/player"; A="$ROOT/app/src/main/java/org/michimusic/mobile/playback"; C="$ROOT/core/src/main/java/org/michimusic/core/models"; D="$ROOT/scripts/mega_wave_r2722_mixer"; S="$ROOT/scripts/mega-wave-r26-jvm"
# Extract the exact production methods, with only the Android manager shell stubbed.
cat "$D/ManagerPrefix.txt" > "$WORK/Manager.kt"
sed -n '/^    private val mixerReadback = UsbMixerReadbackFence()/,/^    @Volatile private var tier2OwnerRuntime:/p' "$P/UsbDacManager.kt" >> "$WORK/Manager.kt"
sed -n '/^    \/\*\* No Binder work on the owner publication/,/^    private fun refreshMixerCaps(/p' "$P/UsbDacManager.kt" | sed '$d' >> "$WORK/Manager.kt"
sed -n '/^    fun isTier2RateEligibleForSession(/,+1p' "$P/UsbDacManager.kt" >> "$WORK/Manager.kt"
cat > "$WORK/Precision.kt" <<'KT'
package org.michimusic.player.wave2
object Wave2PrecisionSinkFactory { fun isPrecisionEnabled() = true }
KT
echo 'fun testSelect(device: AudioDeviceInfo?) = noteMixerSelection(device)' >> "$WORK/Manager.kt"
echo 'fun testRelease() = closeOwnedMixerLifecycle()' >> "$WORK/Manager.kt"
echo '}' >> "$WORK/Manager.kt"
"$KOTLINC" -cp "$COROUTINES" "$WORK/Manager.kt" "$WORK/Precision.kt" "$P/wave2/Wave2Tier2PcmContract.kt" "$P/UsbMixerReadbackFence.kt" "$P/UsbMixerPreferenceLease.kt" "$P/wave2/Wave2UsbMixerWorker.kt" "$P/wave2/Wave2NativeOutputReleaseFence.kt" "$P/wave2/Wave2Tier2OwnerRuntime.kt" "$P/wave2/Wave2Tier2MixerRuntimeBridge.kt" "$P/wave2/Wave2Tier2MixerLifecyclePolicy.kt" "$P/wave2/Wave2Tier2SessionExclusions.kt" "$P/wave2/AndroidTier2PlatformMixerPort.kt" "$P/wave2/Wave2UsbExclusiveArbitrationPolicy.kt" "$A/UsbMixerTrackEvidence.kt" "$A/SignalTruthEditorsReadbackCoordinator.kt" "$A/SignalTruthReadAfterWritePolicy.kt" "$C/SignalTruthEvidence.kt" "$C/SignalTruthPlaybackOccurrence.kt" "$C/SignalTruthRuntimeEvidenceGate.kt" "$S/PostDspModelStub.kt" "$S/SerializationStub.kt" "$D"/*.kt -include-runtime -d "$WORK/test.jar"
java -cp "$WORK/test.jar:$COROUTINES" org.michimusic.player.RunKt
