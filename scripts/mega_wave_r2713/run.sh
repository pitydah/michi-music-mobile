#!/usr/bin/env bash
set -Eeuo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
TMP="$(mktemp -d)"; trap 'rm -rf "$TMP"' EXIT
W="$ROOT/player/src/main/java/org/michimusic/player/wave2"
S="$ROOT/scripts/mega-wave-usb-audio-output-jvm/stubs"
kotlinc -J-Xmx512m "$W"/{Wave2TpdfAudioProcessor,Wave2TpdfQuantizer,Wave2DspPoliciesAndOracle,Wave2CueImportPolicy,Wave2CueProgram,Wave2CueSheetParser}.kt "$S"/{Media3SrcAudioProcessorStubs,Media3CommonStub,AndroidxAnnotationsStub,Media3UnstableApiStub}.kt "$ROOT/scripts/mega_wave_r278_peq/ModeStub.kt" "$ROOT/scripts/mega_wave_r2713/Run.kt" -d "$TMP/test.jar"
kotlin -cp "$TMP/test.jar" org.michimusic.player.wave2.RunKt
