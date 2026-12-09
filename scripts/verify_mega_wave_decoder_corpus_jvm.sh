#!/usr/bin/env bash
set -euo pipefail
ROOT=$(cd "$(dirname "$0")/.." && pwd)
for tool in ffmpeg ffprobe flac python3 kotlinc java; do
  command -v "$tool" >/dev/null || { echo "DECODER_CORPUS=NOT_RUN: missing $tool" >&2; exit 2; }
done
TMP=$(mktemp -d)
trap 'rm -rf "$TMP"' EXIT
python3 "$ROOT/scripts/generate_wave2_codec_corpus.py" --out "$TMP/codecs"
python3 "$ROOT/scripts/prepare_wave2_aiff_reference.py" "$TMP/codecs"
bash "$ROOT/scripts/mega-wave-aiff-jvm/run.sh" "$TMP/codecs"
echo 'DECODER_CORPUS=PASS: AIFF extractor host PCM and seeks; platform ALAC/FLAC/MP3/AAC Android NOT_RUN'
