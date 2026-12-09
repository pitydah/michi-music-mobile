#!/usr/bin/env bash
set -Eeuo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd -P)"
TMP="$(mktemp -d)";trap 'rm -rf "$TMP"' EXIT
kotlinc -J-Xmx512m \
 "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2SincPcmResampler.kt" \
 "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2OptionalPcmSrcAudioProcessor.kt" \
 "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2FinalPcmQuantizer.kt" \
 "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2TpdfQuantizer.kt" \
 "$ROOT/scripts/mega-wave-usb-audio-output-jvm/stubs/Media3SrcAudioProcessorStubs.kt" \
 "$ROOT/scripts/mega-wave-usb-audio-output-jvm/stubs/Media3CommonStub.kt" \
 "$ROOT/scripts/mega-wave-usb-audio-output-jvm/stubs/AndroidxAnnotationsStub.kt" \
 "$ROOT/scripts/mega-wave-usb-audio-output-jvm/stubs/Media3UnstableApiStub.kt" \
 "$ROOT/scripts/mega-wave-usb-audio-output-jvm/RunSrcMedia3.kt" \
 "$ROOT/scripts/mega-wave-usb-audio-output-jvm/RunFinalQuantizer.kt" -d "$TMP/media3-src.jar"
kotlin -cp "$TMP/media3-src.jar" org.michimusic.player.wave2.RunSrcMedia3Kt
kotlin -cp "$TMP/media3-src.jar" org.michimusic.player.wave2.RunFinalQuantizerKt
