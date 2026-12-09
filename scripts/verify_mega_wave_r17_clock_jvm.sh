#!/usr/bin/env bash
set -Eeuo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd -P)"
TMP="$(mktemp -d)"; trap 'rm -rf "$TMP"' EXIT
kotlinc -J-Xmx512m \
 "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2UsbPlayoutClockFence.kt" \
 "$ROOT/scripts/mega-wave-r17-jvm/RunPlayoutClock.kt" -d "$TMP/r17-clock.jar"
kotlin -cp "$TMP/r17-clock.jar" org.michimusic.player.wave2.RunPlayoutClockKt
