#!/usr/bin/env bash
set -Eeuo pipefail
ROOT=$(cd "$(dirname "$0")/.." && pwd)
TMP=$(mktemp -d);trap 'rm -rf "$TMP"' EXIT
kotlinc -J-Xmx512m "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2StageOwnerFence.kt" \
 "$ROOT/app/src/main/java/org/michimusic/mobile/playback/SignalTruthDspStageProjection.kt" \
 "$ROOT/scripts/mega-wave-jvm/RunDspStageGraph.kt" -d "$TMP/graph.jar"
kotlin -cp "$TMP/graph.jar" org.michimusic.mobile.playback.RunDspStageGraphKt
