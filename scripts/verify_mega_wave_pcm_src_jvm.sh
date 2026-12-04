#!/usr/bin/env bash
set -Eeuo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd -P)"
TMP="$(mktemp -d)";trap 'rm -rf "$TMP"' EXIT
kotlinc -J-Xmx512m \
 "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2SincPcmResampler.kt" \
 "$ROOT/scripts/mega-wave-usb-audio-output-jvm/RunPcmSrc.kt" -d "$TMP/src.jar"
kotlin -cp "$TMP/src.jar" org.michimusic.player.wave2.RunPcmSrcKt
