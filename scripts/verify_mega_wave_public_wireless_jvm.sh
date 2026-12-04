#!/usr/bin/env bash
set -euo pipefail
ROOT=$(cd "$(dirname "$0")/.." && pwd)
TMP=$(mktemp -d)
trap 'rm -rf "$TMP"' EXIT
SRC="$ROOT/player/src/main/java/org/michimusic/player/wave2"
kotlinc "$SRC/Wave2BluetoothCodecTruthPolicy.kt" "$SRC/Wave2WirelessDiagnosticsCoordinator.kt" "$ROOT/scripts/mega-wave-jvm/RunPublicWireless.kt" -include-runtime -d "$TMP/public-wireless.jar"
java -jar "$TMP/public-wireless.jar"
