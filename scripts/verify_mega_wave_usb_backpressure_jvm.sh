#!/usr/bin/env bash
# R14: native submit result, tick commit only after success; offline Kotlin only.
set -Eeuo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd -P)"
TMP="$(mktemp -d)";trap 'rm -rf "$TMP"' EXIT
kotlinc -J-Xmx512m \
 "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2Uac2Topology.kt" \
 "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2UacHardwareVolumeAndQuirks.kt" \
 "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2Uac2ClockControl.kt" \
 "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2Uac1Topology.kt" \
 "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2UsbExclusiveEngine.kt" \
 "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2Uac2FeedbackPacer.kt" \
 "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2UsbDecodedPcmBridge.kt" \
 "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2UsbOperationalClock.kt" \
 "$ROOT/scripts/mega-wave-usb-audio-output-jvm/RunBackpressure.kt" \
 -d "$TMP/r14-backpressure.jar"
kotlin -cp "$TMP/r14-backpressure.jar" org.michimusic.player.wave2.RunBackpressureKt
