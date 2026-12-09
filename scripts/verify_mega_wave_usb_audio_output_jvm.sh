#!/usr/bin/env bash
# R14: ByteBuffer/USB PCM admission, backpressure, host completion and clock ageing.
# All tests run without Media3/Android SDK or an attached DAC.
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
 "$ROOT/scripts/mega-wave-usb-audio-output-jvm/RunUsbOutput.kt" \
 -d "$TMP/r14-output.jar"
kotlin -cp "$TMP/r14-output.jar" org.michimusic.player.wave2.RunUsbOutputKt
