#!/usr/bin/env bash
# Host qualification fixtures for the opt-in native lossless decoder.
#
# Builds the exact production JNI source (player/src/main/cpp/wave2_lossless_jni.cpp)
# against the host libFLAC/libavcodec and generates real ALAC and 32-bit FLAC
# fixtures from deterministic integer PCM. The Android instrumented suite needs a
# pinned Android/FFmpeg staging root and bundling assets; this host path lets the
# same JNI entry points run at HEAD on a workstation.
#
# This script never invokes Gradle. The qualification test is executed through
# the gradle-run wrapper:
#
#   ./gradlew :player:testDebugUnitTest \
#     --tests org.michimusic.player.wave2.Wave2Fmt07* \
#     --tests org.michimusic.player.wave2.Wave2Fmt08* --rerun-tasks
#
# Output (gitignored): build/native-lossless-host
set -Eeuo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd -P)"
OUT="$ROOT/build/native-lossless-host"
CPP="$ROOT/player/src/main/cpp"
JAVA_HOME="${JAVA_HOME:-$(dirname "$(dirname "$(readlink -f "$(command -v javac)")")")}"

for binary in g++ ffmpeg ffprobe flac python3 javac; do
  command -v "$binary" >/dev/null || { echo "missing host tool: $binary" >&2; exit 3; }
done
[[ -f "$JAVA_HOME/include/jni.h" ]] || { echo "missing jni.h under $JAVA_HOME" >&2; exit 3; }

rm -rf "$OUT"
mkdir -p "$OUT"

echo "[1/5] host JNI library"
g++ -std=c++17 -O2 -shared -fPIC -Wall -Wextra \
  -I"$JAVA_HOME/include" -I"$JAVA_HOME/include/linux" -I"$CPP" \
  "$CPP/wave2_lossless_jni.cpp" \
  $(pkg-config --libs flac libavcodec libavutil 2>/dev/null || echo -lFLAC -lavcodec -lavutil) \
  -o "$OUT/libmichi_wave2_lossless.so"

echo "[2/5] deterministic source PCM"
python3 - "$OUT" <<'PY'
import math, struct, sys
out = sys.argv[1]
frames = 48_000
pcm24 = []
pcm32 = []
for i in range(frames):
    a24 = int(0.75 * (2 ** 23 - 1) * math.sin(2 * math.pi * 997 * i / frames))
    b24 = int(0.25 * (2 ** 23 - 1) * math.sin(2 * math.pi * 1499 * i / frames))
    pcm24 += [a24 << 8, b24 << 8]
    pcm32 += [int(0.9 * (2 ** 31 - 1) * math.sin(2 * math.pi * 997 * i / frames)),
              int(0.3 * (2 ** 31 - 1) * math.sin(2 * math.pi * 1499 * i / frames))]
with open(f"{out}/src24.raw", "wb") as handle:
    handle.write(struct.pack(f"<{len(pcm24)}i", *pcm24))
with open(f"{out}/src32.raw", "wb") as handle:
    handle.write(struct.pack(f"<{len(pcm32)}i", *pcm32))
PY

echo "[3/5] real ALAC fixture"
ffmpeg -v error -f s32le -ar 48000 -ac 2 -i "$OUT/src24.raw" -c:a alac -y "$OUT/alac.m4a"
ffmpeg -v error -i "$OUT/alac.m4a" -f s32le -y "$OUT/alac.reference.raw"
cmp "$OUT/src24.raw" "$OUT/alac.reference.raw"

echo "[4/5] real 32-bit FLAC fixture"
flac --silent --force --force-raw-format --endian=little --sign=signed \
  --channels=2 --bps=32 --sample-rate=48000 -o "$OUT/flac32.flac" "$OUT/src32.raw"
flac --silent --force -d --force-raw-format --endian=little --sign=signed \
  -o "$OUT/flac32.reference.raw" "$OUT/flac32.flac"
cmp "$OUT/src32.raw" "$OUT/flac32.reference.raw"

echo "[5/5] contract metadata and demuxed packets"
python3 - "$OUT" <<'PY'
import json, struct, subprocess, sys
out = sys.argv[1]
data = open(f"{out}/alac.m4a", "rb").read()
needle = b"\x00\x00\x00\x24alac"
cookie = data.find(needle)
if cookie < 0:
    raise SystemExit("ALAC magic cookie box not found")
open(f"{out}/alac.cookie", "wb").write(data[cookie:cookie + 36])
box = data[cookie:cookie + 36]
assert struct.unpack(">I", box[12:16])[0] == 4096, box.hex()
assert box[17] == 24 and box[21] == 2, box.hex()

flac = open(f"{out}/flac32.flac", "rb").read()
assert flac[:4] == b"fLaC"
open(f"{out}/flac32.info", "wb").write(flac[8:42])

for container, listing in (("alac.m4a", "alac.packets"), ("flac32.flac", "flac32.packets")):
    probe = json.loads(subprocess.check_output(
        ["ffprobe", "-v", "error", "-show_packets", "-of", "json", f"{out}/{container}"]))
    packets = probe["packets"]
    if len(packets) < 3:
        raise SystemExit(f"{container}: expected several packets, got {len(packets)}")
    content = open(f"{out}/{container}", "rb").read()
    with open(f"{out}/{listing}", "w") as handle:
        for packet in packets:
            position, size = int(packet["pos"]), int(packet["size"])
            if position < 0 or size <= 0 or position + size > len(content):
                raise SystemExit(f"{container}: invalid packet geometry")
            handle.write(f"{position} {size}\n")

manifest = {
    "alac": {"rate": 48000, "channels": 2, "bits": 24, "packets": sum(1 for _ in open(f"{out}/alac.packets"))},
    "flac32": {"rate": 48000, "channels": 2, "bits": 32, "packets": sum(1 for _ in open(f"{out}/flac32.packets"))},
    "source_frames": 48000,
    "library": "libmichi_wave2_lossless.so",
}
json.dump(manifest, open(f"{out}/manifest.json", "w"), indent=2, sort_keys=True)
print(json.dumps(manifest, sort_keys=True))
PY

echo "host native lossless fixtures ready: $OUT"
