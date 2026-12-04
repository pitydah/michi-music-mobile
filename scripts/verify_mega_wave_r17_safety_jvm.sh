#!/usr/bin/env bash
set -Eeuo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd -P)"
TMP="$(mktemp -d)"; trap 'rm -rf "$TMP"' EXIT
kotlinc -J-Xmx512m \
 "$ROOT/player/src/main/java/org/michimusic/player/UsbHotplugRecoveryIdentity.kt" \
 "$ROOT/player/src/main/java/org/michimusic/player/Wave2StartupRestoreFence.kt" \
 "$ROOT/player/src/main/java/org/michimusic/player/Wave2ErrorSkipFence.kt" \
 "$ROOT/scripts/mega-wave-r17-jvm/RunSafety.kt" -d "$TMP/r17-safety.jar"
kotlin -cp "$TMP/r17-safety.jar" org.michimusic.player.RunSafetyKt
