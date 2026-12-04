package org.michimusic.player
import org.junit.Test

fun main() {
    val testClasses = listOf(
        org.michimusic.core.models.SignalTruthRuntimeEvidenceGateTest::class.java,
        Wave2PostDspPcmObserverTest::class.java,
    )
    var pass = 0
    var failures = 0
    testClasses.forEach { clazz ->
        val target = clazz.getDeclaredConstructor().newInstance()
        clazz.declaredMethods.filter { it.isAnnotationPresent(Test::class.java) }
            .sortedBy { it.name }.forEach { method ->
                try {
                    method.invoke(target)
                    println("PASS ${clazz.simpleName}.${method.name}")
                    pass++
                } catch (error: Throwable) {
                    System.err.println("FAIL ${clazz.simpleName}.${method.name}: ${error.cause ?: error}")
                    failures++
                }
            }
    }
    println("R26_POST_DSP_JVM=$pass PASS / $failures FAIL")
    check(failures == 0) { "R26 local PCM gating regression failed" }
}
