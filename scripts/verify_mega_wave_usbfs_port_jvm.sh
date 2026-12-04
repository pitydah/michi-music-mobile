#!/usr/bin/env bash
# R12 JNI seam and bus-speed interval contract. No Android SDK or physical DAC.
set -Eeuo pipefail
ROOT="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd -P)"
TMP="$(mktemp -d)"; trap 'rm -rf "$TMP"' EXIT
command -v kotlinc >/dev/null || { echo 'USBFS_PORT=BLOCKED_NO_KOTLINC'; exit 3; }
kotlinc -J-Xmx512m \
  "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2Uac2Topology.kt" \
  "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2UacHardwareVolumeAndQuirks.kt" \
  "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2Uac2ClockControl.kt" \
  "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2Uac1Topology.kt" \
 "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2UsbExclusiveEngine.kt" \
 "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2Uac2FeedbackPacer.kt" \
  "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2AndroidUsbIsoTransportPort.kt" \
  "$ROOT/scripts/mega-wave-usbfs-native/RunUsbFsAdapter.kt" \
  -d "$TMP/wave2-usbfs-port.jar"
kotlin -cp "$TMP/wave2-usbfs-port.jar" org.michimusic.player.wave2.RunUsbFsAdapterKt
