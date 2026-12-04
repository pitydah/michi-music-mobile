#!/usr/bin/env bash
set -Eeuo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd -P)"
TMP="$(mktemp -d)"; trap 'rm -rf "$TMP"' EXIT
D="$ROOT/player/src/main/java/org/michimusic/player/wave2"
T="$ROOT/scripts/mega-wave-r26-jvm"
cat > "$TMP/Run.kt" <<'KT'
import org.michimusic.player.wave2.Wave2CrossfeedAudioProcessorTest
import org.junit.Test
fun main() {
    val instance = Wave2CrossfeedAudioProcessorTest()
    val tests = instance.javaClass.declaredMethods.filter { it.isAnnotationPresent(Test::class.java) }
    check(tests.isNotEmpty())
    for (test in tests) { test.invoke(instance); println("PASS ${test.name}") }
    println("CROSSFEED=${tests.size}/${tests.size} PASS (Media3 stubs, not Android)")
}
KT
kotlinc "$D/Wave2CrossfeedAudioProcessor.kt" "$D/Wave2CrossfeedKernel.kt" "$D/Wave2LocalDspUpstream.kt" \
 "$T/AnnotationsStub.kt" "$T/AudioProcessorStub.kt" "$T/Media3Stub.kt" "$T/UnstableStub.kt" "$T/TestStub.kt" \
 "$ROOT/player/src/test/java/org/michimusic/player/wave2/Wave2CrossfeedAudioProcessorTest.kt" "$TMP/Run.kt" \
 -include-runtime -d "$TMP/test.jar"
java -jar "$TMP/test.jar"
