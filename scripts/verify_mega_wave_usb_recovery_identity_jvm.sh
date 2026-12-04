#!/usr/bin/env bash
set -Eeuo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd -P)"
TMP="$(mktemp -d)";trap 'rm -rf "$TMP"' EXIT
kotlinc -J-Xmx512m "$ROOT/player/src/main/java/org/michimusic/player/UsbHotplugRecoveryIdentity.kt" \
 "$ROOT/scripts/mega-wave-usb-recovery-jvm/RunRecoveryIdentity.kt" -d "$TMP/recovery-identity.jar"
kotlin -cp "$TMP/recovery-identity.jar" org.michimusic.player.RunRecoveryIdentityKt
