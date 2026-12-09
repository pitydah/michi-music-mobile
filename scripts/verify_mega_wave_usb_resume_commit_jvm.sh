#!/usr/bin/env bash
set -Eeuo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd -P)"
TMP="$(mktemp -d)"; trap 'rm -rf "$TMP"' EXIT
kotlinc -J-Xmx512m \
 "$ROOT/player/src/main/java/org/michimusic/player/UsbHotplugRecoveryIdentity.kt" \
 "$ROOT/player/src/main/java/org/michimusic/player/UsbHotplugResumeCompletion.kt" \
 "$ROOT/scripts/mega-wave-usb-recovery-jvm/RunResumeCommit.kt" -d "$TMP/recovery.jar"
kotlin -cp "$TMP/recovery.jar" org.michimusic.player.RunResumeCommitKt
