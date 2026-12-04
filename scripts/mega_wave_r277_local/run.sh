#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT
cat > "$TMP/JUnitStubs.kt" <<'KT'
package org.junit
@Target(AnnotationTarget.FUNCTION) @Retention(AnnotationRetention.RUNTIME) annotation class Test
object Assert {
  fun assertEquals(expected: Any?, actual: Any?) { check(expected == actual) { "expected=$expected actual=$actual" } }
  fun assertTrue(actual: Boolean) { check(actual) }
  fun assertFalse(actual: Boolean) { check(!actual) }
}
KT
# JVM stub uses top-level functions via explicit imports; source tests are otherwise unchanged.
cat > "$TMP/Runner.kt" <<'KT'
import org.junit.Test
fun main() {
    val suites = listOf(org.michimusic.player.wave2.Wave2LibflacDiscontinuityFlushGuardTest(), org.michimusic.core.diagnostics.SignalTruthDiagnosticsEphemeralSaltTest())
    var passed = 0; var failed = 0
    for (suite in suites) for (m in suite.javaClass.declaredMethods.sortedBy { it.name }) {
        if (m.getAnnotation(Test::class.java) == null) continue
        try { m.invoke(suite); println("PASS ${suite.javaClass.simpleName}.${m.name}"); passed++ }
        catch (t: Throwable) { System.err.println("FAIL ${m.name}: ${t.cause ?: t}"); failed++ }
    }
    println("R27.7 JVM $passed PASS / $failed FAIL"); check(failed == 0)
}
KT
kotlinc \
  "$ROOT/core/src/main/java/org/michimusic/core/diagnostics/SignalTruthDiagnosticsEphemeralSalt.kt" \
  "$ROOT/core/src/main/java/org/michimusic/core/diagnostics/SignalTruthDiagnosticsRedactor.kt" \
  "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2LibflacDiscontinuityFlushGuard.kt" \
  "$ROOT/player/src/test/java/org/michimusic/player/wave2/Wave2LibflacDiscontinuityFlushGuardTest.kt" \
  "$ROOT/core/src/test/java/org/michimusic/core/diagnostics/SignalTruthDiagnosticsEphemeralSaltTest.kt" \
  "$TMP/JUnitStubs.kt" "$TMP/Runner.kt" -include-runtime -d "$TMP/check.jar"
java -jar "$TMP/check.jar"
python3 "$ROOT/scripts/audit_fdroid_sbom_licenses.py" --assets-only
bash -n "$ROOT/scripts/verify_mega_wave_r26_visual_avd.sh"
PYTHONDONTWRITEBYTECODE=1 python3 "$ROOT/scripts/mega_wave_r277_local/test_tooling.py"
