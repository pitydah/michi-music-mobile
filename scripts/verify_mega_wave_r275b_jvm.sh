#!/usr/bin/env bash
# JVM-only tests for the real production state machine. No Android / receiver hardware certification.
set -Eeuo pipefail
ROOT="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd -P)"
TMP="$(mktemp -d)"; trap 'rm -rf -- "$TMP"' EXIT
kotlinc \
 "$ROOT/app/src/main/java/org/michimusic/mobile/playback/Wave2RtpNetworkAndAckPolicy.kt" \
 "$ROOT/app/src/main/java/org/michimusic/mobile/playback/Wave2RtpSessionLeaseCoordinator.kt" \
 "$ROOT/app/src/test/java/org/michimusic/mobile/playback/Wave2RtpSessionLeaseCoordinatorTest.kt" \
 "$ROOT/scripts/mega-wave-r275-jvm/JunitStubs.kt" \
 "$ROOT/scripts/mega-wave-r275b-jvm/RunR275B.kt" \
 -include-runtime -d "$TMP/r275b.jar"
java -jar "$TMP/r275b.jar"
