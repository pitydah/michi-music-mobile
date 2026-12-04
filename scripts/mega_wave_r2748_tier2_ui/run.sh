#!/usr/bin/env bash
set -euo pipefail
ROOT=$(cd "$(dirname "$0")/../.." && pwd)
P="$ROOT/player/src/main/java/org/michimusic/player"
D="$ROOT/scripts/mega_wave_r2748_tier2_ui"
TMP=$(mktemp -d); trap 'rm -rf "$TMP"' EXIT
KOTLIN_HOME=$(cd "$(dirname "$(readlink -f "$(command -v kotlinc)")")/.." && pwd)
CORO="$KOTLIN_HOME/lib/kotlinx-coroutines-core-jvm.jar"
# Run host orchestration on a single test event loop, not Android Main. IO remains real.
# The substitutions apply only to temporary test copies, never the production patch.
for f in Wave2ExclusiveLabAccess Wave2Tier2UiControls Wave2UsbExclusiveUiControls; do
    sed 's/Dispatchers.Main.immediate/kotlin.coroutines.EmptyCoroutineContext/g' "$P/$f.kt" > "$TMP/$f.kt"
done
kotlinc -nowarn -cp "$CORO" "$P/Wave2Tier2ConsentTicket.kt" "$P/wave2/Wave2Tier2LabEntry.kt" "$P/wave2/Wave2CalibratedVolumeProbe.kt" "$P/wave2/Wave2Tier2InstrumentProvision.kt" "$P/wave2/Wave2LoopbackVolumeInstrument.kt" "$P/wave2/Wave2UsbLabEntry.kt" "$P/wave2/Wave2UacHardwareVolumeAndQuirks.kt" "$P/wave2/Wave2Uac2FeedbackPacer.kt" "$TMP/"*.kt "$D/"*.kt -include-runtime -d "$TMP/test.jar"
java -cp "$TMP/test.jar:$CORO" org.michimusic.player.RunKt
