#!/usr/bin/env bash
# Diagnostics only: runs the CURRENT Robolectric test source through public-shape JVM fakes.
# This is NOT an Android SDK / Robolectric execution or proof of a physical audio route.
set -Eeuo pipefail
REPO_ROOT=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd -P)
FAKES="$REPO_ROOT/scripts/signal-truth-route-jvm-shape"
for tool in kotlinc kotlin realpath mktemp; do
  command -v "$tool" >/dev/null || { echo "ROUTE_SHAPE=BLOCKED: missing $tool" >&2; exit 3; }
done
KOTLINC=$(realpath -- "$(command -v kotlinc)")
KOTLIN_LIB="$(dirname -- "$(dirname -- "$KOTLINC")")/lib"
COROUTINES="$KOTLIN_LIB/kotlinx-coroutines-core-jvm.jar"
[[ -f "$COROUTINES" ]] || { echo "ROUTE_SHAPE=BLOCKED: coroutines jar not available" >&2; exit 3; }
OUT=$(mktemp -d)
trap 'rm -rf -- "$OUT"' EXIT
# Sources in scripts/ never enter the Android/Gradle compilation classpath.
mkdir -p "$OUT/classes"
kotlinc -cp "$COROUTINES" \
  "$FAKES"/*.kt \
  "$REPO_ROOT/player/src/main/java/org/michimusic/player/AudioRouteObserver.kt" \
  "$REPO_ROOT/player/src/main/java/org/michimusic/player/SignalTruthAudioRouteGenerationPolicy.kt" \
  "$REPO_ROOT/player/src/test/java/org/michimusic/player/SignalTruthRouteObserverLifecycleTest.kt" \
  -d "$OUT/classes"
kotlin -cp "$OUT/classes:$COROUTINES" org.michimusic.player.RunAllKt
printf '%s\n' 'ROUTE_JVM_SHAPE=PASS (non-Android doubles; Robolectric not executed)'
