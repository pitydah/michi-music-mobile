#!/usr/bin/env bash
# R27.5: deterministic standalone tests for candidate pure policies only.
# Does NOT build Media3/Gradle or certify hardware, Bluetooth, RTP, or OPRA releases.
set -Eeuo pipefail
ROOT="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd -P)"
command -v kotlinc >/dev/null && command -v java >/dev/null || {
  echo 'MEGA_WAVE_R27_5_POLICY_JVM=BLOCKED: Kotlin/JVM unavailable'; exit 3;
}
TMP="$(mktemp -d)"; trap 'rm -rf -- "$TMP"' EXIT
kotlinc \
  "$ROOT/player/src/main/java/org/michimusic/player/UsbHotplugMediaSessionPlayPolicy.kt" \
  "$ROOT/player/src/main/java/org/michimusic/player/Wave2ManualStallRetryPolicy.kt" \
  "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2Tier2MixerLifecyclePolicy.kt" \
  "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2BluetoothCodecTruthPolicy.kt" \
  "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2CodecFormatErrorPolicy.kt" \
  "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2AlacMagicCookieValidator.kt" \
  "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2OpraAttributionPolicy.kt" \
  "$ROOT/app/src/main/java/org/michimusic/mobile/playback/Wave2RtpNetworkAndAckPolicy.kt" \
  "$ROOT/app/src/main/java/org/michimusic/mobile/playback/SignalTruthReadAfterWritePolicy.kt" \
  "$ROOT/player/src/test/java/org/michimusic/player/wave2/Wave2R275PlayerPoliciesTest.kt" \
  "$ROOT/app/src/test/java/org/michimusic/mobile/playback/Wave2R275AppPoliciesTest.kt" \
  "$ROOT/scripts/mega-wave-r275-jvm/JunitStubs.kt" \
  "$ROOT/scripts/mega-wave-r275-jvm/R275HardeningTests.kt" \
  "$ROOT/scripts/mega-wave-r275-jvm/RunR275Offline.kt" \
  -include-runtime -d "$TMP/r275-policies.jar"
java -jar "$TMP/r275-policies.jar"
