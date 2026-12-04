#!/usr/bin/env bash
# R11 UAC2 descriptor, control, ISO pacing, native-transport gate. NO Android USB or bit-perfect certification.
set -Eeuo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd -P)"
TMP="$(mktemp -d)"; trap 'rm -rf "$TMP"' EXIT
command -v kotlinc >/dev/null && command -v kotlin >/dev/null || { echo 'USB_EXCLUSIVE_JVM=BLOCKED_NO_KOTLIN'; exit 3; }
kotlinc -J-Xmx512m \
 "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2Uac2Topology.kt" \
 "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2UacHardwareVolumeAndQuirks.kt" \
 "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2Uac2ClockControl.kt" \
 "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2Uac1Topology.kt" \
 "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2UsbExclusiveEngine.kt" \
 "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2Uac2FeedbackPacer.kt" \
 "$ROOT/scripts/mega-wave-usb-exclusive-jvm/RunUsbExclusive.kt" \
 "$ROOT/scripts/mega-wave-usb-exclusive-jvm/RunUac1.kt" \
 -d "$TMP/usb-exclusive.jar"
kotlin -cp "$TMP/usb-exclusive.jar" org.michimusic.player.wave2.RunUsbExclusiveKt
kotlin -cp "$TMP/usb-exclusive.jar" org.michimusic.player.wave2.RunUac1Kt

# The adapter is compiled against explicitly named Android USB Host stubs only to
# detect Kotlin/port wiring errors. This is not an Android SDK or device test.
kotlinc -J-Xmx512m \
 "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2Uac2Topology.kt" \
 "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2UacHardwareVolumeAndQuirks.kt" \
 "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2Uac2ClockControl.kt" \
 "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2Uac1Topology.kt" \
 "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2UsbExclusiveEngine.kt" \
 "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2Uac2FeedbackPacer.kt" \
 "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2UsbExclusiveArbitrationPolicy.kt" \
 "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2AndroidUsbExclusiveHostPort.kt" \
 "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2AndroidUsbIsoTransportPort.kt" \
 "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2UsbAuthorizedUac2Scan.kt" \
 "$ROOT/scripts/mega-wave-usb-exclusive-jvm/AndroidContextStub.kt" \
 "$ROOT/scripts/mega-wave-usb-exclusive-jvm/AndroidUsbHostStubs.kt" \
 "$ROOT/scripts/mega-wave-usb-exclusive-jvm/RunUac1.kt" \
 "$ROOT/scripts/mega-wave-usb-exclusive-jvm/RunUsbAndroidPort.kt" \
 -d "$TMP/usb-android-adapter.jar"
kotlin -cp "$TMP/usb-android-adapter.jar" org.michimusic.player.wave2.RunUsbAndroidPortKt
