package org.michimusic.player.wave2

import org.junit.Test

fun main() {
    val suite = Wave2CueBatchPolicyTest()
    val cases = suite.javaClass.declaredMethods
        .filter { it.isAnnotationPresent(Test::class.java) }
        .sortedBy { it.name }
    require(cases.size == 20) { "Expected 20 pure JVM atomic CUE contracts, found ${cases.size}" }
    cases.forEach { test ->
        try {
            test.invoke(suite)
            println("PASS CUE_ATOMIC_${test.name}")
        } catch (e: java.lang.reflect.InvocationTargetException) {
            throw IllegalStateException("FAIL CUE_ATOMIC_${test.name}", e.cause)
        }
    }
    println("MEGA_WAVE_CUE_ATOMIC_JVM=${cases.size}/${cases.size}_PASS")
}
