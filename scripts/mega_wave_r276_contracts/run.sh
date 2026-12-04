#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT
cat > "$TMP/JUnitStubs.kt" <<'KT'
package org.junit
@Target(AnnotationTarget.FUNCTION) @Retention(AnnotationRetention.RUNTIME) annotation class Test
object Assert {
  fun assertEquals(expected:Any?, actual:Any?) { if (expected != actual) error("expected=[$expected] actual=[$actual]") }
  fun assertTrue(actual:Boolean) { if (!actual) error("expected true") }
  fun assertFalse(actual:Boolean) { if (actual) error("expected false") }
  fun assertNull(actual:Any?) { if (actual != null) error("expected null actual $actual") }
  fun assertNotNull(actual:Any?) { if (actual == null) error("expected nonnull") }
}
KT
cat > "$TMP/Runner.kt" <<'KT'
import org.junit.Test
fun main() {
 val suites=listOf(
   org.michimusic.player.wave2.Wave2R2711DiagnosticsTest(),
   org.michimusic.player.wave2.Wave2R276SanitizedSafetyTest(),
   org.michimusic.player.wave2.Wave2Bloque15SanitizedPlayerTest(),
   org.michimusic.mobile.playback.Wave2R276ReadbackTest(),
   org.michimusic.mobile.playback.SignalTruthEditorsReadbackCoordinatorTest(),
 )
 var ok=0;var failed=0
 for (suite in suites) for (m in suite::class.java.declaredMethods.sortedBy { it.name }) {
   if (m.getAnnotation(Test::class.java)==null) continue
   try { m.invoke(suite);println("PASS ${suite::class.simpleName}.${m.name}");ok++ }
   catch(e:Throwable) { failed++;System.err.println("FAIL ${suite::class.simpleName}.${m.name}: ${e.cause ?:e}") }
 }
 println("R27.11 diagnostic and R27.6 isolated $ok PASS / $failed FAIL")
 check(failed==0)
}
KT
SRC="$ROOT";DEPS="$ROOT"
new_sources=(
"$SRC/player/src/main/java/org/michimusic/player/wave2/Wave2WirelessDiagnosticsCoordinator.kt"
"$SRC/player/src/main/java/org/michimusic/player/wave2/Wave2Tier2MixerRuntimeBridge.kt"
"$SRC/player/src/main/java/org/michimusic/player/wave2/Wave2UsbSyncModePolicy.kt"
"$SRC/player/src/main/java/org/michimusic/player/wave2/Wave2UsbExclusiveArbitrationPolicy.kt"
"$SRC/player/src/main/java/org/michimusic/player/wave2/Wave2UsbIsoErrorAndHealthPolicy.kt"
"$SRC/app/src/main/java/org/michimusic/mobile/playback/SignalTruthEditorsReadbackCoordinator.kt"
)
dep_sources=(
"$DEPS/player/src/main/java/org/michimusic/player/wave2/Wave2BluetoothCodecTruthPolicy.kt"
"$DEPS/player/src/main/java/org/michimusic/player/wave2/Wave2Tier2SessionExclusions.kt"
"$DEPS/player/src/main/java/org/michimusic/player/wave2/Wave2Tier2MixerLifecyclePolicy.kt"
"$DEPS/app/src/main/java/org/michimusic/mobile/playback/SignalTruthReadAfterWritePolicy.kt"
)
tests=(
"$SRC/player/src/test/java/org/michimusic/player/wave2/Wave2R2711DiagnosticsTest.kt"
"$SRC/player/src/test/java/org/michimusic/player/wave2/Wave2R276SanitizedSafetyTest.kt"
"$SRC/player/src/test/java/org/michimusic/player/wave2/Wave2Bloque15SanitizedPlayerTest.kt"
"$SRC/app/src/test/java/org/michimusic/mobile/playback/Wave2R276ReadbackTest.kt"
"$SRC/app/src/test/java/org/michimusic/mobile/playback/SignalTruthEditorsReadbackCoordinatorTest.kt"
)
kotlinc "${dep_sources[@]}" "${new_sources[@]}" "${tests[@]}" "$TMP/JUnitStubs.kt" "$TMP/Runner.kt" -include-runtime -d "$TMP/test.jar"
java -jar "$TMP/test.jar"
