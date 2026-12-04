#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
K="$ROOT/player/src/main/java/org/michimusic/player/wave2"
D="$ROOT/scripts/mega_wave_r2716_hal"
TMP="$(mktemp -d)";trap 'rm -rf "$TMP"' EXIT
kotlinc -nowarn "$K/AndroidTier2PlatformMixerPort.kt" "$K/Wave2Tier2MixerRuntimeBridge.kt" "$K/Wave2Tier2OwnerRuntime.kt" "$K/Wave2Tier2MixerLifecyclePolicy.kt" "$K/Wave2Tier2SessionExclusions.kt" "$K/Wave2UsbExclusiveArbitrationPolicy.kt" "$D"/*.kt -include-runtime -d "$TMP/test.jar"
java -jar "$TMP/test.jar"
