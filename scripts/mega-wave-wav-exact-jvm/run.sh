#!/usr/bin/env bash
set -Eeuo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
TMP="$(mktemp -d)"; trap 'rm -rf "$TMP"' EXIT
SRC="$ROOT/player/src/main/java/org/michimusic/player/wave2"
STUB="$ROOT/scripts/mega-wave-aiff-jvm/stubs"
args=()
if [[ "${1:-}" == --real-wav ]]; then
  command -v ffmpeg >/dev/null
  for bits in 16 24 32; do
    for channels in 1 2; do
      path="$TMP/real-${bits}-${channels}.wav"
      ffmpeg -v error -f lavfi -i 'sine=frequency=997:sample_rate=48000:duration=0.25' -ac "$channels" -c:a "pcm_s${bits}le" "$path"
      ffmpeg -v error -i "$path" -c:a "pcm_s${bits}le" -f "s${bits}le" "$path.pcm"
      args+=("$path")
    done
  done
fi
kotlinc "$SRC/Wave2CueExactPcmWindow.kt" "$SRC/Wave2WavPcm.kt" "$SRC/MichiWavExactExtractor.kt" \
 "$SRC/Wave2AiffPcm.kt" "$SRC/MichiAiffCleanRoomExtractor.kt" "$SRC/Wave2RawCueGeometry.kt" "$SRC/Wave2RawCuePreflight.kt" \
 "$STUB/AndroidAnnotations.kt" "$STUB/Media3Stubs.kt" "$STUB/Media3UtilStub.kt" "$STUB/Media3ExtractorStubs.kt" \
 "$ROOT/scripts/mega-wave-wav-exact-jvm/RunWav.kt" -include-runtime -d "$TMP/wav.jar"
java -jar "$TMP/wav.jar" "${args[@]}"
