#!/usr/bin/env bash
# Explicit offline candidate build. Inputs must be independently reviewed source checkouts.
set -euo pipefail
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
: "${ANDROID_NDK_HOME:?Set Android NDK root}"
: "${WAVE2_FLAC_SOURCE:?Set clean libFLAC >=1.4 source checkout}"
: "${WAVE2_FFMPEG_SOURCE:?Set clean FFmpeg 7.1+ source checkout}"
# Candidate pins, not a claim of a current security review or distribution approval.
readonly flac_pin=1507800de4b70e21be71f38caa0d9079d0bc6e45
readonly ffmpeg_pin=db69d06eeeab4f46da15030a80d539efb4503ca8
: "${WAVE2_FLAC_COMMIT:=$flac_pin}"
: "${WAVE2_FFMPEG_COMMIT:=$ffmpeg_pin}"
[[ $WAVE2_FLAC_COMMIT == "$flac_pin" && $WAVE2_FFMPEG_COMMIT == "$ffmpeg_pin" ]] || { echo 'Source pins differ; review and update the recipe first' >&2; exit 2; }
: "${WAVE2_LOSSLESS_OUT:?Set new output directory}"
flac=$(realpath "$WAVE2_FLAC_SOURCE"); ffmpeg=$(realpath "$WAVE2_FFMPEG_SOURCE")
ndk=$(realpath "$ANDROID_NDK_HOME")
for pair in "$flac:$WAVE2_FLAC_COMMIT" "$ffmpeg:$WAVE2_FFMPEG_COMMIT"; do
  src=${pair%:*}; sha=${pair##*:}
  [[ $sha =~ ^[0-9a-f]{40}$ && $(git -C "$src" rev-parse HEAD) == "$sha" && -z $(git -C "$src" status --porcelain --untracked-files=all) ]] || { echo "Unverified or dirty source: $src" >&2; exit 2; }
done
read -r -a abis <<< "${WAVE2_ABIS:-arm64-v8a armeabi-v7a x86_64 x86}"
(( ${#abis[@]} > 0 )) || { echo 'No target ABI' >&2; exit 2; }
declare -A seen_abi=()
for abi in "${abis[@]}"; do
  case "$abi" in arm64-v8a|armeabi-v7a|x86_64|x86) ;; *) echo "Unsupported ABI: $abi" >&2; exit 2 ;; esac
  [[ ! ${seen_abi[$abi]+present} ]] || { echo "Duplicate ABI: $abi" >&2; exit 2; }
  seen_abi[$abi]=1
done
[[ ! -e $WAVE2_LOSSLESS_OUT ]] || { echo 'Output must not exist' >&2; exit 2; }
mkdir -p "$WAVE2_LOSSLESS_OUT"; out=$(realpath "$WAVE2_LOSSLESS_OUT")
# Record the exact committed archive digests before materializing scratch trees.
python3 "$SCRIPT_DIR/wave2_native_provenance.py" --flac "$flac" --ffmpeg "$ffmpeg" > "$out/source-archive-provenance.json"
work=$(mktemp -d); trap 'rm -rf "$work"' EXIT
# Ignored generated files are not detected by git status; never compile them.
# Materialize exact pinned tracked trees in scratch, without touching source checkouts.
mkdir "$work/flac-src" "$work/ffmpeg-src"
git -C "$flac" archive --format=tar "$flac_pin" | tar -xf - -C "$work/flac-src"
git -C "$ffmpeg" archive --format=tar "$ffmpeg_pin" | tar -xf - -C "$work/ffmpeg-src"
flac="$work/flac-src"; ffmpeg="$work/ffmpeg-src"
host=${WAVE2_NDK_HOST:-linux-x86_64}; tool="$ndk/toolchains/llvm/prebuilt/$host/bin"
[[ -x "$tool/llvm-ar" ]] || exit 2
api=31
for abi in "${abis[@]}"; do
  case $abi in
    arm64-v8a) arch=aarch64; triple=aarch64-linux-android ;;
    armeabi-v7a) arch=arm; triple=armv7a-linux-androideabi ;;
    x86_64) arch=x86_64; triple=x86_64-linux-android ;;
    x86) arch=x86; triple=i686-linux-android ;;
    *) echo "Unsupported ABI: $abi" >&2; exit 2 ;;
  esac
  prefix="$out/$abi"; mkdir -p "$prefix"
  # API 31 provides fseeko/ftello via __RENAME(fseeko64) on 32-bit Bionic; check_function_exists misses it without <stdio.h>.
  cmake -S "$flac" -B "$work/flac-$abi" -DCMAKE_TOOLCHAIN_FILE="$ndk/build/cmake/android.toolchain.cmake" \
    -DANDROID_ABI="$abi" -DANDROID_PLATFORM="android-$api" -DCMAKE_BUILD_TYPE=Release \
    -DCMAKE_INSTALL_PREFIX="$prefix" -DCMAKE_INSTALL_LIBDIR=lib -DCMAKE_POSITION_INDEPENDENT_CODE=ON \
    -DBUILD_SHARED_LIBS=OFF -DBUILD_PROGRAMS=OFF -DBUILD_EXAMPLES=OFF -DBUILD_TESTING=OFF \
    -DBUILD_DOCS=OFF -DINSTALL_MANPAGES=OFF -DBUILD_CXXLIBS=OFF -DWITH_OGG=OFF -DHAVE_FSEEKO=1
  cmake --build "$work/flac-$abi" --parallel "${WAVE2_JOBS:-4}"
  cmake --install "$work/flac-$abi"
  mkdir -p "$work/ffmpeg-$abi"
  (cd "$work/ffmpeg-$abi"; "$ffmpeg/configure" --prefix="$prefix" --libdir="$prefix/lib" \
    --target-os=android --arch="$arch" --enable-cross-compile --cc="$tool/$triple$api-clang" \
    --cxx="$tool/$triple$api-clang++" --ar="$tool/llvm-ar" --ranlib="$tool/llvm-ranlib" \
    --nm="$tool/llvm-nm" --strip="$tool/llvm-strip" --enable-pic --enable-static --disable-shared \
    --disable-everything --enable-decoder=alac --disable-autodetect --disable-network --disable-programs \
    --disable-doc --disable-avdevice --disable-avformat --disable-avfilter --disable-postproc \
    --disable-swscale --disable-swresample --disable-asm --disable-gpl --disable-nonfree --disable-version3;
    make -j"${WAVE2_JOBS:-4}"; make install)
  for archive in libFLAC.a libavcodec.a libavutil.a; do test -s "$prefix/lib/$archive"; done
  (cd "$prefix"; sha256sum lib/libFLAC.a lib/libavcodec.a lib/libavutil.a > archives.sha256
    # Hash headers actually passed to the compiler as well as archives.
    find include -type f -print0 | LC_ALL=C sort -z | xargs -0 sha256sum > headers.sha256
    test -s headers.sha256)
done
printf 'FLAC %s\nFFmpeg %s\nNDK %s\nAPI %s\n' "$WAVE2_FLAC_COMMIT" "$WAVE2_FFMPEG_COMMIT" "$(cat "$ndk/source.properties")" "$api" > "$out/source-provenance.txt"
cp "$flac/COPYING.Xiph" "$out/FLAC-COPYING.Xiph"
cp "$ffmpeg/COPYING.LGPLv2.1" "$out/FFmpeg-COPYING.LGPLv2.1"
# Static LGPL linkage is NOT approved for distribution: source/relinking audit remains mandatory.
printf 'FLAC %s\nFFmpeg %s\nAPI %s\n' "$flac_pin" "$ffmpeg_pin" "$api" > "$out/source-pins.txt"
# Written last: interrupted builds cannot be mistaken for a complete dependency root.
printf 'michi-wave2-lossless-v1\n' > "$out/complete.txt"
echo "Candidate dependencies staged at $out; build debug only with -PmichiNativeLosslessRoot=$out"
