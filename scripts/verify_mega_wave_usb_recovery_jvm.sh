#!/usr/bin/env bash
# Mega Wave R3: execute production USB recovery orchestration plus actual JUnit tests
# on Kotlin/JVM; does NOT represent physical DAC or Android SDK validation.
set -Eeuo pipefail
ROOT="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd -P)"
command -v kotlinc >/dev/null && command -v kotlin >/dev/null || { echo 'MEGA_WAVE_USB_RECOVERY_JVM=BLOCKED'; exit 3; }
TMP="$(mktemp -d)"; trap 'rm -rf -- "$TMP"' EXIT
kotlinc \
 "$ROOT/player/src/main/java/org/michimusic/player/UsbHotplugRendererRecovery.kt" \
 "$ROOT/player/src/test/java/org/michimusic/player/UsbHotplugRendererRecoveryTest.kt" \
 "$ROOT/scripts/mega-wave-usb-recovery-jvm/JunitStubs.kt" \
 "$ROOT/scripts/mega-wave-usb-recovery-jvm/RunRecovery.kt" \
 -d "$TMP/recovery.jar"
kotlin -cp "$TMP/recovery.jar" org.michimusic.player.RunRecoveryKt
