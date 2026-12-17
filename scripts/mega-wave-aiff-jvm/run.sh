#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT
SRC="$ROOT/player/src/main/java/org/michimusic/player/wave2"
TEST="$ROOT/player/src/test/java/org/michimusic/player/wave2/Wave2AiffPcmTest.kt"
STUB="$ROOT/scripts/mega-wave-aiff-jvm/stubs"
kotlinc "$SRC/Wave2AiffPcm.kt" "$SRC/Wave2CueExactPcmWindow.kt" "$SRC/MichiAiffCleanRoomExtractor.kt" "$SRC/Wave2WavPcm.kt" "$SRC/MichiWavExactExtractor.kt" "$SRC/Wave2RawCueGeometry.kt" "$SRC/Wave2RawCuePreflight.kt" \
  "$SRC/Wave2AiffExtractorsFactory.kt" "$STUB"/*.kt \
  "$ROOT/scripts/mega-wave-aiff-jvm/tests/AiffOfflineTests.kt" \
  -include-runtime -d "$TMP/main.jar"
java -jar "$TMP/main.jar" "$@"
kotlinc "$SRC/Wave2AiffPcm.kt" "$SRC/Wave2CueExactPcmWindow.kt" "$SRC/MichiAiffCleanRoomExtractor.kt" "$SRC/Wave2WavPcm.kt" "$SRC/MichiWavExactExtractor.kt" "$SRC/Wave2RawCueGeometry.kt" "$SRC/Wave2RawCuePreflight.kt" \
  "$SRC/Wave2AiffExtractorsFactory.kt" "$STUB"/*.kt \
  "$TEST" "$ROOT/scripts/mega-wave-aiff-jvm/tests/RunJunitOffline.kt" \
  -include-runtime -d "$TMP/junit.jar"
java -jar "$TMP/junit.jar"
# OC-09: exact AIFF directory + unchanged WAV path, using the same host stubs.
kotlinc "$SRC/Wave2AiffPcm.kt" "$SRC/Wave2CueExactPcmWindow.kt" "$SRC/MichiAiffCleanRoomExtractor.kt" "$SRC/Wave2WavPcm.kt" "$SRC/MichiWavExactExtractor.kt" "$SRC/Wave2RawCueGeometry.kt" "$SRC/Wave2RawCuePreflight.kt" \
  "$STUB"/*.kt "$ROOT/scripts/mega-wave-aiff-jvm/tests/AiffExactDirectoryTests.kt" \
  -include-runtime -d "$TMP/exact-directory.jar"
java -jar "$TMP/exact-directory.jar"
