#!/usr/bin/env bash
# Host contract tests only: no real Media3, Android, JNI or codec libraries.
set -Eeuo pipefail
ROOT=$(cd "$(dirname "$0")/../.." && pwd)
H="$ROOT/scripts/mega-wave-lossless-jvm"; P="$ROOT/player/src/main/java/org/michimusic/player/wave2"
TMP=$(mktemp -d); trap 'rm -rf "$TMP"' EXIT
KOTLIN_LIB="$(cd "$(dirname "$(readlink -f "$(command -v kotlinc)")")/../lib" && pwd)"
COROUTINES="$KOTLIN_LIB/kotlinx-coroutines-core-jvm.jar"
[[ -f "$COROUTINES" ]] || { echo "Kotlin coroutines host jar missing" >&2; exit 3; }
kotlinc -J-Xmx512m "$H/Common.kt" "$H/Util.kt" "$H/Annotations.kt" "$H/LocalInspection"*.kt -d "$TMP/common.jar"
javac -cp "$TMP/common.jar" -d "$TMP/classes" "$H/"*.java "$P/Wave2RendererStreamEpoch.java"
kotlinc -J-Xmx512m -cp "$TMP/common.jar:$TMP/classes:$COROUTINES" "$P/Wave2AlacLocalInspection.kt" "$P/Wave2AlacMagicCookieValidator.kt" "$P/Wave2NativeLosslessExtractor.kt" "$P/Wave2AlacExactTiming.kt" "$P/Wave2AlacMp4Proof.kt" "$P/Wave2AlacMp4Preflight.kt" "$P/Wave2CueExactPcmWindow.kt" "$P/Wave2AacGaplessProof.kt" "$P/Wave2AacGaplessExtractor.kt" "$H/RunAacGapless.kt" "$H/RunLossless.kt" -d "$TMP/test.jar"
ARGS=()
if [[ ${1:-} == --real-mp4 ]]; then
 python3 "$H/real_mp4_fixtures.py" "$TMP/fixtures"
 ffmpeg -v error -f lavfi -i 'sine=frequency=997:sample_rate=44100' -af 'atrim=end_sample=132357' -c:a aac -movflags +faststart "$TMP/fixtures/aac-fast.m4a"
 ffmpeg -v error -f lavfi -i 'sine=frequency=997:sample_rate=48000' -af 'atrim=end_sample=16017' -c:a aac "$TMP/fixtures/aac-tail.m4a"
 ARGS=("$TMP/fixtures")
elif [[ $# != 0 ]]; then
 echo "usage: $0 [--real-mp4]" >&2; exit 2
fi
kotlin -cp "$TMP/common.jar:$TMP/classes:$TMP/test.jar:$COROUTINES" org.michimusic.player.wave2.RunLosslessKt "${ARGS[@]}"
"${CXX:-c++}" -std=c++17 -Wall -Wextra -Werror -fsanitize=undefined -fno-sanitize-recover=all \
 -I "$ROOT/player/src/main/cpp" "$H/test_pcm.cpp" -o "$TMP/test_pcm"
"$TMP/test_pcm"
