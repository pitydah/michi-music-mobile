#!/usr/bin/env bash
# R27.4: evidence-only buffering stall tests with genuine production policy.
# Does not execute Gradle, simulate AudioTrack or certify an Android output.
set -Eeuo pipefail
ROOT="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd -P)"
command -v kotlinc >/dev/null && command -v java >/dev/null || {
  echo 'MEGA_WAVE_R27_4_BUFFERING_STALL_JVM=BLOCKED'; exit 3;
}
TMP="$(mktemp -d)"; trap 'rm -rf -- "$TMP"' EXIT
kotlinc   "$ROOT/player/src/main/java/org/michimusic/player/Wave2BufferingStallWatchdog.kt"   "$ROOT/player/src/test/java/org/michimusic/player/Wave2BufferingStallWatchdogTest.kt"   "$ROOT/scripts/mega-wave-usb-recovery-jvm/JunitStubs.kt"   "$ROOT/scripts/mega-wave-buffering-jvm/RunBufferingTests.kt"   -include-runtime -d "$TMP/r274-buffering.jar"
java -jar "$TMP/r274-buffering.jar"
