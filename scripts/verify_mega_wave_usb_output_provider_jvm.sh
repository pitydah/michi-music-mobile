#!/usr/bin/env bash
# R15 production AudioOutputProvider interface verified against exact Media3 1.9 signatures using stubs.
set -Eeuo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd -P)"
TMP="$(mktemp -d)"; trap 'rm -rf "$TMP"' EXIT
kotlinc -J-Xmx512m \
 "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2Uac2Topology.kt" \
 "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2UacHardwareVolumeAndQuirks.kt" \
 "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2Uac2ClockControl.kt" \
 "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2Uac1Topology.kt" \
 "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2UsbExclusiveEngine.kt" \
 "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2Uac2FeedbackPacer.kt" \
 "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2UsbDecodedPcmBridge.kt" \
 "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2UsbPlayoutClockFence.kt" \
 "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2UsbOperationalClock.kt" \
 "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2UsbMedia3AudioOutput.kt" \
 "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2UsbMedia3OutputProvider.kt" \
 "$ROOT/scripts/mega-wave-usb-audio-output-jvm/stubs/AndroidAudioDeviceStub.kt" \
 "$ROOT/scripts/mega-wave-usb-audio-output-jvm/stubs/AndroidAudioFormatStub.kt" \
 "$ROOT/scripts/mega-wave-usb-audio-output-jvm/stubs/Media3CommonStub.kt" \
 "$ROOT/scripts/mega-wave-usb-audio-output-jvm/stubs/Media3ProviderCommonStub.kt" \
 "$ROOT/scripts/mega-wave-usb-audio-output-jvm/stubs/Media3ProviderStubs.kt" \
 "$ROOT/scripts/mega-wave-usb-audio-output-jvm/stubs/Media3AudioOutputStub.kt" \
 "$ROOT/scripts/mega-wave-usb-audio-output-jvm/RunOutputProvider.kt" \
 -d "$TMP/r15-provider.jar"
kotlin -cp "$TMP/r15-provider.jar" org.michimusic.player.wave2.RunOutputProviderKt
