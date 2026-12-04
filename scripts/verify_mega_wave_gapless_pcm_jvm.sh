#!/usr/bin/env bash
set -Eeuo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd -P)"
TMP="$(mktemp -d)"; trap 'rm -rf "$TMP"' EXIT
kotlinc -J-Xmx512m \
 "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2SincPcmResampler.kt" \
 "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2GaplessPcmStitcher.kt" \
 "$ROOT/scripts/mega-wave-gapless-jvm/RunGapless.kt" -d "$TMP/gapless.jar"
kotlin -cp "$TMP/gapless.jar" org.michimusic.player.wave2.RunGaplessKt

bash "$ROOT/scripts/mega-wave-gapless-jvm/native/run.sh"
