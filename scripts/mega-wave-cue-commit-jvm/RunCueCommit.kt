package org.michimusic.player.wave2

import org.junit.Test
fun main() {
    val suites = listOf(Wave2CueQueueMutationPolicyTest(), Wave2CuePlaybackCommitPolicyTest(), Wave2CueMediaSessionEpochTest())
    var passed = 0
    for (suite in suites) {
        val tests = suite.javaClass.declaredMethods.filter { it.isAnnotationPresent(Test::class.java) }.sortedBy { it.name }
        for (test in tests) {
            try { test.invoke(suite) } catch (e: java.lang.reflect.InvocationTargetException) {
                throw IllegalStateException("FAILED ${suite.javaClass.simpleName}.${test.name}", e.cause)
            }
            println("PASS CUE_COMMIT_${suite.javaClass.simpleName}_${test.name}")
            passed++
        }
    }
    require(passed == 41) { "Expected 41 R9 tests, observed $passed" }
    println("MEGA_WAVE_CUE_COMMIT_JVM=$passed/$passed"+"_PASS")
}
