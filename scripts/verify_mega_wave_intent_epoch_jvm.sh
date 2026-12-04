#!/usr/bin/env bash
# Verify actual upstream Michi Intelligence policy and Mega Wave epoch fence.
# No Android, Media3 or USB certification is implied.
set -Eeuo pipefail
ROOT="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd -P)"
command -v kotlinc >/dev/null && command -v kotlin >/dev/null || {
  echo 'MEGA_WAVE_R2_MI_INTENT_EPOCH_JVM=BLOCKED'; exit 3;
}
OUT="$(mktemp -d)"; trap 'rm -rf -- "$OUT"' EXIT
kotlinc \
 "$ROOT/core/src/main/java/org/michimusic/core/intelligence/MichiPlaybackIntentFence.kt" \
 "$ROOT/app/src/main/java/org/michimusic/mobile/playback/SignalTruthReceiverEpochPolicy.kt" \
 "$ROOT/scripts/mega-wave-jvm/RunIntentEpoch.kt" \
 -d "$OUT/intent.jar"
kotlin -cp "$OUT/intent.jar" org.michimusic.mobile.playback.RunIntentEpochKt
