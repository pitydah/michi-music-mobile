#!/usr/bin/env bash
# Runs the production virtual-CUE durability policy under Kotlin/JVM. No Android.
set -Eeuo pipefail
ROOT="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd -P)"
command -v kotlinc >/dev/null && command -v kotlin >/dev/null || exit 3
TMP="$(mktemp -d)"; trap 'rm -rf -- "$TMP"' EXIT
kotlinc \
 "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2CuePersistencePolicy.kt" \
 "$ROOT/player/src/test/java/org/michimusic/player/wave2/Wave2CuePersistencePolicyTest.kt" \
 "$ROOT/scripts/mega-wave-usb-recovery-jvm/JunitStubs.kt" \
 "$ROOT/scripts/mega-wave-cue-persistence-jvm/RunCuePersistence.kt" \
 -d "$TMP/cue-persistence.jar"
kotlin -cp "$TMP/cue-persistence.jar" org.michimusic.player.wave2.RunCuePersistenceKt
