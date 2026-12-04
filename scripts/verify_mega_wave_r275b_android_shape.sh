#!/usr/bin/env bash
# COMPILATION-ONLY contract of the Android adapter against minimal public API stubs.
# This is NOT a Gradle build or on-device validation.
set -Eeuo pipefail
ROOT="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd -P)"
TMP="$(mktemp -d)"; trap 'rm -rf -- "$TMP"' EXIT
kotlinc \
 "$ROOT/app/src/main/java/org/michimusic/mobile/playback/Wave2RtpNetworkAndAckPolicy.kt" \
 "$ROOT/app/src/main/java/org/michimusic/mobile/playback/Wave2RtpSessionLeaseCoordinator.kt" \
 "$ROOT/app/src/main/java/org/michimusic/mobile/playback/Wave2AndroidRtpWifiLease.kt" \
 "$ROOT/scripts/mega-wave-r275b-android-stubs/AndroidStubs.kt" \
 "$ROOT/scripts/mega-wave-r275b-android-stubs/NetStubs.kt" \
 "$ROOT/scripts/mega-wave-r275b-android-stubs/WifiStubs.kt" \
 "$ROOT/scripts/mega-wave-r275b-android-stubs/SystemStubs.kt" \
 "$ROOT/scripts/mega-wave-r275b-android-stubs/LogStubs.kt" \
 -d "$TMP/r275b-adapter.jar"
echo 'MEGA_WAVE_R275B_ANDROID_ADAPTER_SHAPE=PASS (STUBS ONLY, SDK/GRADLE NOT_RUN)'
