#!/usr/bin/env bash
set -euo pipefail
ROOT=$(cd "$(dirname "$0")/../.." && pwd); P="$ROOT/player/src/main/java/org/michimusic/player"; D="$ROOT/scripts/mega_wave_r2724_renderer"; H="$ROOT/scripts/mega_wave_r2716_hal"; S="$ROOT/scripts/mega-wave-usb-audio-output-jvm/stubs"
TMP=$(mktemp -d);trap 'rm -rf "$TMP"' EXIT
kotlinc -nowarn "$P/SignalTruthAudioRouteGenerationPolicy.kt" "$P/wave2/"{Wave2Tier2PcmContract,Wave2Tier2OwnerRuntime,Wave2NativeOutputReleaseFence,Wave2Tier2LabEntry,Wave2UsbLabEntry,Wave2Uac2FeedbackPacer,Wave2UsbExclusiveEngine,Wave2Uac2Topology,Wave2Uac1Topology,Wave2UacHardwareVolumeAndQuirks,Wave2Uac2ClockControl,Wave2SwitchingAudioOutputProvider,Wave2Tier2MixerRuntimeBridge,Wave2Tier2MixerLifecyclePolicy,Wave2Tier2SessionExclusions,Wave2UsbExclusiveArbitrationPolicy,AndroidTier2PlatformMixerPort}.kt "$H/AndroidMediaStub.kt" "$H/Annotations.kt" "$ROOT/scripts/mega_wave_r2722_mixer/BuildStub.kt" "$S/AndroidxAnnotationsStub.kt" "$S/Media3UnstableApiStub.kt" "$S/Media3CommonStub.kt" "$D"/*.kt -include-runtime -d "$TMP/test.jar"
java -jar "$TMP/test.jar"
