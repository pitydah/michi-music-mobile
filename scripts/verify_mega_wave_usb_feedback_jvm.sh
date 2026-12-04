#!/usr/bin/env bash
# R13: deterministic explicit-feedback pacing and PCM identity; no Android or DAC.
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
 "$ROOT/scripts/mega-wave-usbfs-native/RunUsbFeedback.kt" \
 -d "$TMP/usb-r13.jar"
kotlin -cp "$TMP/usb-r13.jar" org.michimusic.player.wave2.RunUsbFeedbackKt
