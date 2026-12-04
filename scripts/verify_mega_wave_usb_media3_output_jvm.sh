#!/usr/bin/env bash
# R14: public Media3 1.9.0 AudioOutput API surface via exact local stubs.
# The Android Gradle/media3 binary is NOT available; do not claim real typechecking.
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
 "$ROOT/scripts/mega-wave-usb-audio-output-jvm/stubs/Media3AudioOutputStub.kt" \
 "$ROOT/scripts/mega-wave-usb-audio-output-jvm/stubs/Media3CommonStub.kt" \
 "$ROOT/scripts/mega-wave-usb-audio-output-jvm/stubs/AndroidAudioDeviceStub.kt" \
 "$ROOT/scripts/mega-wave-usb-audio-output-jvm/RunMedia3Output.kt" \
 -d "$TMP/r14-media3.jar"
kotlin -cp "$TMP/r14-media3.jar" org.michimusic.player.wave2.RunMedia3OutputKt
