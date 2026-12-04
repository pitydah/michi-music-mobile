#!/usr/bin/env bash
set -Eeuo pipefail
ROOT="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd -P)"
P="$ROOT/player/src/main/java/org/michimusic/player"
TMP="$(mktemp -d)"; trap 'rm -rf -- "$TMP"' EXIT
kotlinc "$P/Wave2LegacyMediaKeyGate.kt" "$P/Wave2MediaSessionPlayGatePlayer.kt" "$P/UsbHotplugMediaSessionPlayPolicy.kt" "$P/Wave2ManualStallRetryPolicy.kt" "$ROOT"/scripts/mega-wave-r2730-keys-jvm/*.kt -include-runtime -d "$TMP/keys.jar"
java -jar "$TMP/keys.jar"
